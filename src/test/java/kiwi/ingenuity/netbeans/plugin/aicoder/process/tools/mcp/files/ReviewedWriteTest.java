package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.files;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionDecision;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.ui.PermissionDiffPolicy;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEventListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpHookServer;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolInterface;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReviewedWriteTest {

    @TempDir
    Path temp;

    private McpHookServer server(boolean ownConfig) {
        McpHookServer server = new McpHookServer(0) {
            @Override
            public boolean isOwnSessionConfigFile(String id, String path) {
                return ownConfig;
            }
        };
        server.registerSession("review-test", AiTypeEnum.CLAUDE, List.of(), false);
        return server;
    }

    @Test
    void exemptionOffShowsReviewEvenForOwnConfig() throws Exception {
        Path path = temp.resolve("memory.txt");
        AtomicInteger prompts = new AtomicInteger();
        FakeSession session = new FakeSession(event -> {
            if (event instanceof PermissionEvent permission) {
                prompts.incrementAndGet();
                permission.response().complete(PermissionDecision.denied("test"));
            }
        });
        String result = ReviewedWrite.write(server(true), session, path.toString(), "new", false, true);
        assertTrue(result.contains("rejected"), result);
        assertEquals(1, prompts.get());
        assertFalse(Files.exists(path));
    }

    @Test
    void missingListenerRefusesWriteAndEdit() throws Exception {
        Path path = Files.writeString(temp.resolve("file.txt"), "before");
        FakeSession session = new FakeSession(null);
        assertTrue(ReviewedWrite.write(server(false), session, path.toString(), "after", false, true).contains("no listener"));
        assertTrue(ReviewedWrite.edit(server(false), session, path.toString(), "before", "after", false, -1, false, true).contains("no listener"));
        assertEquals("before", Files.readString(path));
    }

    @Test
    void failedSecondEditLeavesFileUnchangedAndDoesNotPrompt() throws Exception {
        Path path = Files.writeString(temp.resolve("file.txt"), "alpha beta");
        FakeSession session = new FakeSession(event -> fail("Invalid edit list must not prompt"));
        String result = ReviewedWrite.edits(server(false), session, path.toString(),
                                            List.of(new ReviewedWrite.Edit("alpha", "changed", false),
                                                    new ReviewedWrite.Edit("absent", "replacement", false)), false, true);
        assertTrue(result.contains("not found"), result);
        assertEquals("alpha beta", Files.readString(path));
    }

    @Test
    void ambiguousEditIsRefusedWithoutWriting() throws Exception {
        Path path = Files.writeString(temp.resolve("file.txt"), "same same");
        String result = ReviewedWrite.edits(server(false),
                                            new FakeSession(event -> fail("Ambiguous edit must not prompt")), path.toString(),
                                            List.of(new ReviewedWrite.Edit("same", "new", false)), false, true);
        assertTrue(result.contains("not unique"), result);
        assertEquals("same same", Files.readString(path));
    }

    // Item a: a file changed on disk while the diff is open is refused with a clear message.
    @Test
    void staleFileWhileDiffOpenIsRefusedForWrite() throws Exception {
        Path path = Files.writeString(temp.resolve("stale-write.txt"), "before");
        FakeSession session = new FakeSession(event -> {
            if (event instanceof PermissionEvent permission) {
                writeQuietly(path, "changed by someone else");
                permission.response().complete(new PermissionDecision(true, null));
            }
        });

        String result = ReviewedWrite.write(server(false), session, path.toString(), "after", false, true);

        assertTrue(result.contains("file changed while the diff was open; re-read and retry"), result);
        assertFalse(result.contains("not found"), result);
        assertEquals("changed by someone else", Files.readString(path));
    }

    @Test
    void staleFileWhileDiffOpenIsRefusedForEdit() throws Exception {
        Path path = Files.writeString(temp.resolve("stale-edit.txt"), "before");
        FakeSession session = new FakeSession(event -> {
            if (event instanceof PermissionEvent permission) {
                writeQuietly(path, "changed by someone else");
                permission.response().complete(new PermissionDecision(true, null));
            }
        });

        String result = ReviewedWrite.edit(server(false), session, path.toString(), "before", "after", false, -1, false, true);

        assertTrue(result.contains("file changed while the diff was open; re-read and retry"), result);
        assertFalse(result.contains("not found"), result);
        assertEquals("changed by someone else", Files.readString(path));
    }

    @Test
    void staleFileWhileDiffOpenIsRefusedForEdits() throws Exception {
        Path path = Files.writeString(temp.resolve("stale-edits.txt"), "alpha beta");
        FakeSession session = new FakeSession(event -> {
            if (event instanceof PermissionEvent permission) {
                writeQuietly(path, "zzz");
                permission.response().complete(new PermissionDecision(true, null));
            }
        });

        String result = ReviewedWrite.edits(server(false), session, path.toString(),
                                            List.of(new ReviewedWrite.Edit("alpha", "one", false)), false, true);

        assertTrue(result.contains("file changed while the diff was open; re-read and retry"), result);
        assertEquals("zzz", Files.readString(path));
    }

    // Item b: edits are matched against the original content, applied in one pass, and all-or-nothing.
    @Test
    void independentEditsEachMatchTheOriginalContent() {
        assertEquals("one two", ReviewedWrite.applyEdits("alpha beta",
                                                         List.of(new ReviewedWrite.Edit("alpha", "one", false),
                                                                 new ReviewedWrite.Edit("beta", "two", false))));
    }

    @Test
    void chainedEditDoesNotSeeTheResultOfAnEarlierEdit() {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, ()
                                                        -> ReviewedWrite.applyEdits("same same", List.of(new ReviewedWrite.Edit("same", "next", true),
                                                                                                         new ReviewedWrite.Edit("next", "done", true))));
        assertTrue(failure.getMessage().contains("edit 2: oldString was not found in the original content"),
                   failure.getMessage());
    }

    @Test
    void overlappingEditsNameBothEditNumbers() {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, ()
                                                        -> ReviewedWrite.applyEdits("abcdef", List.of(new ReviewedWrite.Edit("abc", "X", false),
                                                                                                      new ReviewedWrite.Edit("cde", "Y", false))));
        assertTrue(failure.getMessage().contains("edit 1 overlaps edit 2"), failure.getMessage());
    }

    @Test
    void replaceAllAppliesEveryOccurrenceFromTheEnd() {
        assertEquals("bb bb", ReviewedWrite.applyEdits("a a", List.of(new ReviewedWrite.Edit("a", "bb", true))));
    }

    @Test
    void nonReplaceAllEditNeedsExactlyOneMatchInTheOriginal() {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, ()
                                                        -> ReviewedWrite.applyEdits("aaa", List.of(new ReviewedWrite.Edit("aa", "b", false))));
        assertTrue(failure.getMessage().contains("edit 1: oldString is not unique"), failure.getMessage());
    }

    @Test
    void failedEditInAListChangesNothing() throws Exception {
        Path path = Files.writeString(temp.resolve("all-or-nothing.txt"), "alpha beta");
        String result = ReviewedWrite.edits(server(false),
                                            new FakeSession(event -> fail("A failed list must not prompt")), path.toString(),
                                            List.of(new ReviewedWrite.Edit("alpha", "one", false),
                                                    new ReviewedWrite.Edit("beta", "two", false),
                                                    new ReviewedWrite.Edit("missing", "x", false)), false, true);

        assertTrue(result.contains("edit 3: oldString was not found"), result);
        assertEquals("alpha beta", Files.readString(path));
    }

    // Item c: an unchanged proposal reports success without opening the diff.
    @Test
    void writeOfIdenticalContentSkipsTheDiff() throws Exception {
        Path path = Files.writeString(temp.resolve("same.txt"), "same");
        FakeSession session = new FakeSession(event -> fail("An unchanged write must not open the diff"));

        String result = ReviewedWrite.write(server(false), session, path.toString(), "same", false, true);

        assertTrue(result.startsWith("No changes"), result);
    }

    @Test
    void editsThatProduceTheSameTextSkipTheDiff() throws Exception {
        Path path = Files.writeString(temp.resolve("same-edits.txt"), "alpha");
        FakeSession session = new FakeSession(event -> fail("An unchanged edit must not open the diff"));

        String result = ReviewedWrite.edits(server(false), session, path.toString(),
                                            List.of(new ReviewedWrite.Edit("alpha", "alpha", false)), false, true);

        assertTrue(result.startsWith("No changes"), result);
        assertEquals("alpha", Files.readString(path));
    }

    // Item d: proposed content over 2 MB is refused before review.
    @Test
    void oversizedContentIsRefusedBeforeAnyPrompt() throws Exception {
        Path path = Files.writeString(temp.resolve("big.txt"), "small");
        FakeSession session = new FakeSession(event -> fail("Oversized content must not prompt"));

        String result = ReviewedWrite.write(server(false), session, path.toString(),
                                            "x".repeat(ReviewedWrite.MAX_PROPOSED_BYTES + 1), false, true);

        assertTrue(result.contains("proposed content is " + (ReviewedWrite.MAX_PROPOSED_BYTES + 1) + " bytes"), result);
        assertTrue(result.contains("the limit is " + ReviewedWrite.MAX_PROPOSED_BYTES + " bytes"), result);
        assertEquals("small", Files.readString(path));
    }

    // Item e: a blank or null file path is refused first, at every entry point, before any listener is touched.
    @Test
    void blankFilePathIsRefusedFirstAtEveryEntryPoint() {
        AtomicInteger prompts = new AtomicInteger();
        FakeSession session = new FakeSession(event -> prompts.incrementAndGet());

        assertTrue(ReviewedWrite.write(null, session, " ", "x", false, true).contains("is required"));
        assertTrue(ReviewedWrite.edit(null, session, null, "a", "b", false, -1, false, true).contains("is required"));
        assertTrue(ReviewedWrite.saveNew(null, session, "", "x", false, true).contains("is required"));
        assertTrue(ReviewedWrite.edits(null, session, "", List.of(new ReviewedWrite.Edit("a", "b", false)), false, true)
                .contains("is required"));
        assertEquals(0, prompts.get());
    }

    // Item f: path, then listener refusal, then content.
    @Test
    void listenerRefusalComesBeforeTheContentChecks() throws Exception {
        Path path = Files.writeString(temp.resolve("order.txt"), "small");

        String result = ReviewedWrite.write(server(false), new FakeSession(null), path.toString(),
                                            "x".repeat(ReviewedWrite.MAX_PROPOSED_BYTES + 1), false, true);

        assertTrue(result.contains("no listener"), result);
        assertFalse(result.contains("bytes"), result);
    }

    // Item g: decode and encode failures name the charset rather than the raw exception.
    @Test
    void undecodableFileSaysItIsNotValidInItsCharset() throws Exception {
        Path path = temp.resolve("bad-bytes.txt");
        Files.write(path, new byte[]{(byte) 0xC3, (byte) 0x28});

        String result = ReviewedWrite.edits(server(false), new FakeSession(null), path.toString(),
                                            List.of(new ReviewedWrite.Edit("a", "b", false)), false, false);

        assertTrue(result.contains("file is not valid "), result);
        assertFalse(result.contains("MalformedInput"), result);
    }

    @Test
    void unencodableContentSaysItIsNotValidInItsCharset() throws Exception {
        Path path = Files.writeString(temp.resolve("unencodable.txt"), "ok");
        FakeSession session = new FakeSession(event -> fail("Unencodable content must not prompt"));

        String result = ReviewedWrite.write(server(false), session, path.toString(), "" + (char) 0xD800, false, true);

        assertTrue(result.contains("file is not valid "), result);
        assertEquals("ok", Files.readString(path));
    }

    @Test
    void externalEditsUseEditOperationAndDisplayLabel() throws Exception {
        Path path = Files.writeString(temp.resolve("external-edit.txt"), "original");
        AtomicReference<PermissionEvent> captured = new AtomicReference<>();
        FakeSession session = new FakeSession(event -> {
            if (event instanceof PermissionEvent permission) {
                captured.set(permission);
                permission.response().complete(PermissionDecision.denied("test"));
            }
        });
        ReviewedWrite.edits(server(false), session, path.toString(),
                            List.of(new ReviewedWrite.Edit("original", "proposed", false)),
                            false, true, "notes_AddHeader (Sample)");

        PermissionEvent event = captured.get();
        assertNotNull(event);
        assertEquals("Edit", event.toolName());
        assertEquals("notes_AddHeader (Sample)", event.displayLabel());
        assertEquals(event.displayLabel(), event.label());
        assertEquals("original", event.oldString());
        assertEquals("proposed", event.newString());
        assertFalse(event.replaceAll());
        PermissionDiffPolicy.Decision decision = PermissionDiffPolicy.decide(event.toolName(), path.toString(),
                                                                             "original", event.oldString(), event.newString(), event.writeContent(), event.replaceAll());
        assertEquals(PermissionDiffPolicy.Outcome.SHOW_DIFF, decision.outcome());
        assertEquals("proposed", decision.proposedContent());
    }

    @Test
    void externalCreateUsesWriteOperationAndDisplayLabel() {
        Path path = temp.resolve("external-create.txt");
        AtomicReference<PermissionEvent> captured = new AtomicReference<>();
        FakeSession session = new FakeSession(event -> {
            if (event instanceof PermissionEvent permission) {
                captured.set(permission);
                permission.response().complete(PermissionDecision.denied("test"));
            }
        });
        ReviewedWrite.saveNew(server(false), session, path.toString(), "content",
                              false, true, "notes_Create (Sample)");

        PermissionEvent event = captured.get();
        assertNotNull(event);
        assertEquals("Write", event.toolName());
        assertEquals("notes_Create (Sample)", event.displayLabel());
        assertEquals(event.displayLabel(), event.label());
    }

    @Test
    void builtinPermissionConstructorsUseOperationAsLabel() {
        PermissionEvent edit = new PermissionEvent("Edit", "file", "old", "new", null,
                                                   false, new CompletableFuture<>());
        PermissionEvent write = new PermissionEvent("Write", "file", null, null, "content",
                                                    new CompletableFuture<>());
        assertNull(edit.displayLabel());
        assertEquals("Edit", edit.label());
        assertNull(write.displayLabel());
        assertEquals("Write", write.label());
    }

    @Test
    void wholeOriginalEditPolicyHandlesEmptyOriginal() {
        PermissionDiffPolicy.Decision decision = PermissionDiffPolicy.decide(
                "Edit", "file", "", "", "content", null, false);
        assertEquals(PermissionDiffPolicy.Outcome.SHOW_DIFF, decision.outcome());
        assertEquals("content", decision.proposedContent());
    }

    private static void writeQuietly(Path path, String text) {
        try {
            Files.writeString(path, text);
        }
        catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final class FakeSession extends AbstractAiSession {

        private final AiProcessEventListener listener;

        FakeSession(AiProcessEventListener listener) {
            super(AiSession.create(null, AiTypeEnum.CLAUDE));
            this.listener = listener;
        }

        @Override
        public String getId() {
            return "review-test";
        }

        @Override
        public AiProcessEventListener getAiProcessEventListener() {
            return listener;
        }

        @Override
        public Map<McpToolEnum, McpToolInterface> getMcpToolHandlers() {
            return Map.of();
        }
    }
}
