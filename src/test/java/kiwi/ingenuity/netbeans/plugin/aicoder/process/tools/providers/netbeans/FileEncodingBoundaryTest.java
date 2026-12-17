package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.providers.netbeans;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionDecision;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEventListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpHookServer;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolInterface;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.files.ReviewedWrite;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.api.queries.FileEncodingQuery;
import org.netbeans.spi.queries.FileEncodingQueryImplementation;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.util.Lookup;
import org.openide.util.lookup.Lookups;
import org.openide.util.lookup.ProxyLookup;

class FileEncodingBoundaryTest {

    @TempDir
    Path directory;

    private static String boundaryText() {
        return "a".repeat(4095) + "—" + "b".repeat(4093) + "—\nTAIL_MARKER\n";
    }

    private static void withUtf8Query(Runnable action) {
        withQuery(StandardCharsets.UTF_8, action);
    }

    private static void withQuery(Charset selected, Runnable action) {
        Lookup provider = Lookups.fixed(new FileEncodingQueryImplementation() {
            @Override
            public Charset getEncoding(FileObject file) {
                return selected;
            }
        });
        Lookup remainder = Lookups.exclude(Lookup.getDefault(), FileEncodingQueryImplementation.class);
        Lookups.executeWith(new ProxyLookup(provider, remainder), action);
    }

    private static Charset queryCharset() throws IOException {
        return queryCharset(StandardCharsets.UTF_8);
    }

    private static Charset queryCharset(Charset selected) throws IOException {
        FileObject file = FileUtil.createMemoryFileSystem().getRoot().createData("encoding.txt");
        AtomicReference<Charset> result = new AtomicReference<>();
        withQuery(selected, () -> result.set(FileEncodingQuery.getEncoding(file)));
        assertNotNull(result.get(), "use the charset returned by FileEncodingQuery");
        return result.get();
    }

    @Test
    void decodingRetainsMultibyteCharactersAcrossTheQueryHeadBoundary() throws IOException {
        String expected = boundaryText();
        assertEquals(expected, RefactoringProvider.decodeText(expected.getBytes(StandardCharsets.UTF_8), queryCharset()));
    }

    @Test
    void encodingRetainsAllCharactersAndTheTail() throws IOException {
        String expected = boundaryText() + "c".repeat(4095) + "🎉\n";
        assertArrayEquals(expected.getBytes(StandardCharsets.UTF_8),
                          RefactoringProvider.encodeText(expected, queryCharset()));
    }

    @Test
    void ordinaryAndRawReadsRetainTheTail() throws IOException {
        String expected = boundaryText();
        Path file = directory.resolve("read.txt");
        Files.writeString(file, expected, StandardCharsets.UTF_8);
        withUtf8Query(() -> {
            String ordinary = EditorContextProvider.getFileContent(file.toString(), 0, 0, false);
            assertTrue(ordinary.contains("TAIL_MARKER"), ordinary);
            assertEquals(expected, EditorContextProvider.getFileContent(file.toString(), 0, 0, true));
            assertEquals("TAIL_MARKER\n", EditorContextProvider.getFileContent(file.toString(), 2, 2, true));
        });
    }

    @Test
    void applyEditAfterTheBoundaryDoesNotTruncateTheFile() throws IOException {
        String expected = boundaryText();
        Path file = directory.resolve("edit.txt");
        Files.writeString(file, expected, StandardCharsets.UTF_8);
        withUtf8Query(() -> assertTrue(RefactoringProvider.applyEdit(file.toString(), "TAIL_MARKER", "EDITED_TAIL")
                .contains("updated and saved")));
        assertEquals(expected.replace("TAIL_MARKER", "EDITED_TAIL"), Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void newAndExistingFileWritesRetainAllBytes() throws IOException {
        String expected = boundaryText();
        Path file = directory.resolve("write.txt");
        withUtf8Query(() -> assertTrue(RefactoringProvider.writeFileContent(file.toString(), expected)
                .contains("created and saved")));
        assertEquals(expected, Files.readString(file, StandardCharsets.UTF_8));
        withUtf8Query(() -> assertTrue(RefactoringProvider.writeFileContent(file.toString(), expected + "END")
                .contains("updated and saved")));
        assertEquals(expected + "END", Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void malformedDecodingIsRejected() throws IOException {
        Charset charset = queryCharset();
        assertThrows(IOException.class, () -> RefactoringProvider.decodeText(new byte[]{(byte) 0xE2}, charset));
        byte[] tail = new byte[8193];
        Arrays.fill(tail, (byte) 'a');
        tail[tail.length - 1] = (byte) 0xE2;
        assertThrows(IOException.class, () -> RefactoringProvider.decodeText(tail, charset));
    }

    @Test
    void malformedEncodingIsRejected() throws IOException {
        Charset charset = queryCharset();
        assertThrows(IOException.class, () -> RefactoringProvider.encodeText(String.valueOf((char) 0xD800), charset));
    }

    @Test
    void emptyAndShortFilesDecodeThroughTheProxy() throws IOException {
        for (String expected : new String[]{"", "héllo"}) {
            assertEquals(expected, RefactoringProvider.decodeText(expected.getBytes(StandardCharsets.UTF_8), queryCharset()));
        }
    }

    @Test
    void fourByteCharactersCrossBothDecodeBoundaries() throws IOException {
        String expected = "a".repeat(4095) + "🎉" + "b".repeat(4092) + "🎉\nTAIL\n";
        assertEquals(expected, RefactoringProvider.decodeText(expected.getBytes(StandardCharsets.UTF_8), queryCharset()));
    }

    @Test
    void surrogatePairsCrossBothEncodeBoundaries() throws IOException {
        String expected = "a".repeat(4095) + "🎉" + "b".repeat(4094) + "🎉\nTAIL\n";
        assertArrayEquals(expected.getBytes(StandardCharsets.UTF_8), RefactoringProvider.encodeText(expected, queryCharset()));
    }

    @Test
    void byteOrderMarksDoNotCauseFalseMalformedRefusals() throws IOException {
        String text = "héllo 🎉";
        byte[] utf8 = ("﻿" + text).getBytes(StandardCharsets.UTF_8);
        assertEquals("﻿" + text, RefactoringProvider.decodeText(utf8, queryCharset()));
        byte[] littleEndian = new byte[text.getBytes(StandardCharsets.UTF_16LE).length + 2];
        littleEndian[0] = (byte) 0xFF;
        littleEndian[1] = (byte) 0xFE;
        System.arraycopy(text.getBytes(StandardCharsets.UTF_16LE), 0, littleEndian, 2, littleEndian.length - 2);
        assertEquals(text, RefactoringProvider.decodeText(littleEndian, queryCharset(StandardCharsets.UTF_16)));
    }

    @Test
    void reviewedWriteValidatesBeforeOpeningReview() throws IOException {
        Path file = directory.resolve("review.txt");
        Files.writeString(file, "original", StandardCharsets.UTF_8);
        AtomicInteger reviews = new AtomicInteger();
        String id = "encoding-review";
        AbstractAiSession session = new AbstractAiSession(AiSession.create(null, AiTypeEnum.CODEX)) {
            @Override
            public String getId() {
                return id;
            }

            @Override
            public AiProcessEventListener getAiProcessEventListener() {
                return event -> {
                    if (event instanceof PermissionEvent permission) {
                        reviews.incrementAndGet();
                        permission.response().complete(PermissionDecision.denied("test"));
                    }
                };
            }

            @Override
            public Map<McpToolEnum, McpToolInterface> getMcpToolHandlers() {
                return Map.of();
            }
        };
        McpHookServer server = new McpHookServer(0);
        server.registerSession(id, AiTypeEnum.CODEX, List.of(directory.toFile()), true);
        try {
            withUtf8Query(() -> {
                String valid = ReviewedWrite.write(server, session, file.toString(), boundaryText(), false, true);
                assertTrue(valid.contains("rejected"), valid);
                assertEquals(1, reviews.get());
                String problem = ReviewedWrite.write(server, session, file.toString(),
                                                     String.valueOf((char) 0xD800), false, true);
                assertTrue(problem.contains("not valid UTF-8"), problem);
                assertTrue(problem.contains("fix the project encoding or convert the file"), problem);
                assertEquals(1, reviews.get(), "invalid content must not open a review");
            });
        }
        finally {
            server.unregisterSession(id);
        }
        assertEquals("original", Files.readString(file, StandardCharsets.UTF_8));
    }

    @Test
    void editAndWriteRefuseMalformedExistingBytesWithoutChangingThem() throws IOException {
        Path file = directory.resolve("malformed.txt");
        byte[] original = new byte[]{'o', 'l', 'd', (byte) 0xE2};
        Files.write(file, original);
        withUtf8Query(() -> {
            String edit = RefactoringProvider.applyEdit(file.toString(), "old", "new");
            assertTrue(edit.contains("not valid UTF-8"), edit);
            assertTrue(edit.contains("fix the project encoding or convert the file"), edit);
            String write = RefactoringProvider.writeFileContent(file.toString(), "replacement");
            assertTrue(write.contains("not valid UTF-8"), write);
            assertTrue(write.contains("fix the project encoding or convert the file"), write);
        });
        assertArrayEquals(original, Files.readAllBytes(file));
    }

    @Test
    void creationRefusesMalformedProposedTextWithRecoveryAdvice() {
        Path file = directory.resolve("invalid-new.txt");
        withUtf8Query(() -> {
            String result = RefactoringProvider.writeFileContent(file.toString(), String.valueOf((char) 0xD800));
            assertTrue(result.startsWith("Write refused:"), result);
            assertTrue(result.contains("not valid UTF-8"), result);
            assertTrue(result.contains("fix the project encoding or convert the file"), result);
        });
    }

    /**
     * A content detector may advertise UTF-8 while selecting another concrete charset after inspecting a header.
     * Wrapping it with FileEncodingQuery exercises its public charset contract without relying on internal classes.
     */
    private static Charset advertisedUtf8Detector(Charset detected) {
        return new Charset("UTF-8", new String[0]) {
            @Override
            public boolean contains(Charset other) {
                return detected.contains(other);
            }

            @Override
            public CharsetDecoder newDecoder() {
                return detected.newDecoder();
            }

            @Override
            public CharsetEncoder newEncoder() {
                return detected.newEncoder();
            }
        };
    }

    @Test
    void declaredXmlEncodingIsPreservedEvenWhenTheQueryNameDiffers() throws IOException {
        String text = "<?xml version='1.0' encoding='ISO-8859-1'?><root>café</root>";
        Charset latin1 = StandardCharsets.ISO_8859_1;
        Charset queried = queryCharset(advertisedUtf8Detector(latin1));

        assertEquals(text, RefactoringProvider.decodeText(text.getBytes(latin1), queried));
        assertArrayEquals(text.getBytes(latin1), RefactoringProvider.encodeText(text, queried));
    }

    @Test
    void htmlStyleDetectionIsPreservedWithoutParsingHeadersOurselves() throws IOException {
        String text = "<html><meta charset='windows-1252'><body>price €</body></html>";
        Charset windows = Charset.forName("windows-1252");
        Charset queried = queryCharset(advertisedUtf8Detector(windows));

        assertEquals(text, RefactoringProvider.decodeText(text.getBytes(windows), queried));
        assertArrayEquals(text.getBytes(windows), RefactoringProvider.encodeText(text, queried));
    }

    @Test
    void unpairedLowAndInteriorSurrogatesAreRefused() throws IOException {
        Charset queried = queryCharset();
        assertThrows(IOException.class, () -> RefactoringProvider.encodeText(String.valueOf((char) 0xDC00), queried));
        assertThrows(IOException.class, () -> RefactoringProvider.encodeText("before" + (char) 0xD800 + "after", queried));
    }

    @Test
    void noncanonicalWindows31jBytesRemainReadable() throws IOException {
        byte[] original = new byte[]{(byte) 0x87, (byte) 0x90};
        Charset selected = queryCharset(Charset.forName("windows-31j"));
        assertEquals("≒", RefactoringProvider.decodeText(original, selected));
    }

    @Test
    void decodeOnlyCharsetsRemainReadableButRefuseEncoding() throws IOException {
        Assumptions.assumeTrue(Charset.isSupported("x-JISAutoDetect"));
        Charset selected = Charset.forName("x-JISAutoDetect");
        for (Charset queried : List.of(selected, queryCharset(selected))) {
            assertEquals("hello", RefactoringProvider.decodeText("hello".getBytes(StandardCharsets.US_ASCII), queried));
            IOException refusal = assertThrows(IOException.class, () -> RefactoringProvider.encodeText("hello", queried));
            assertTrue(refusal.getMessage().contains("fix the project encoding or convert the file"));
        }
    }

    private static Charset droppingDecoder(boolean replaceA) {
        return new Charset(replaceA ? "US-ASCII" : "UTF-8", new String[0]) {
            @Override
            public boolean contains(Charset other) {
                return false;
            }

            @Override
            public CharsetDecoder newDecoder() {
                return new CharsetDecoder(this, 1, 1) {
                    @Override
                    protected CoderResult decodeLoop(ByteBuffer input, CharBuffer output) {
                        while (input.hasRemaining()) {
                            int value = input.get(input.position()) & 0xFF;
                            if (value >= 128) {
                                input.get();
                                continue;
                            }
                            if (!output.hasRemaining()) {
                                return CoderResult.OVERFLOW;
                            }
                            input.get();
                            output.put((char) (replaceA && value == 'A' ? 'B' : value));
                        }
                        return CoderResult.UNDERFLOW;
                    }
                };
            }

            @Override
            public CharsetEncoder newEncoder() {
                return StandardCharsets.UTF_8.newEncoder();
            }
        };
    }

    @Test
    void silentMalformedTailLossIsRefusedIndependentlyOfNetBeans() {
        byte[] damaged = new byte[]{'o', 'k', (byte) 0xFF};
        assertThrows(IOException.class, () -> RefactoringProvider.decodeText(damaged, droppingDecoder(false)));
    }

    private static Charset surrogateSplittingEncoder() {
        return new Charset("UTF-8", new String[0]) {
            @Override
            public boolean contains(Charset other) {
                return false;
            }

            @Override
            public CharsetDecoder newDecoder() {
                return StandardCharsets.UTF_8.newDecoder();
            }

            @Override
            public CharsetEncoder newEncoder() {
                return new CharsetEncoder(this, 1, 4) {
                    @Override
                    protected CoderResult encodeLoop(CharBuffer input, ByteBuffer output) {
                        while (input.hasRemaining()) {
                            char value = input.get(input.position());
                            if (Character.isSurrogate(value)) {
                                return CoderResult.malformedForLength(1);
                            }
                            if (!output.hasRemaining()) {
                                return CoderResult.OVERFLOW;
                            }
                            input.get();
                            output.put((byte) value);
                        }
                        return CoderResult.UNDERFLOW;
                    }
                };
            }
        };
    }

    @Test
    void validPairsSurviveAFaultyDetectingEncoderIndependentlyOfNetBeans() throws IOException {
        String text = "a".repeat(4095) + "🎉";
        assertArrayEquals(text.getBytes(StandardCharsets.UTF_8),
                          RefactoringProvider.encodeText(text, surrogateSplittingEncoder()));
    }

    @Test
    void utf16WithoutABomAndAmbiguousLittleEndianBomRemainReadable() throws IOException {
        String text = "héllo 🎉";
        assertEquals(text, RefactoringProvider.decodeText(text.getBytes(StandardCharsets.UTF_16BE),
                                                          queryCharset(StandardCharsets.UTF_16)));
        byte[] withLeadingNul = new byte[]{(byte) 0xFF, (byte) 0xFE, 0, 0, 'A', 0};
        Charset detected = queryCharset(advertisedUtf8Detector(StandardCharsets.UTF_16));
        assertEquals(String.valueOf((char) 0) + "A", RefactoringProvider.decodeText(withLeadingNul, detected));
    }

    @Test
    void utf32ByteOrderMarksRemainReadableInBothOrders() throws IOException {
        String text = "héllo 🎉";
        for (String name : List.of("UTF-32BE", "UTF-32LE")) {
            Assumptions.assumeTrue(Charset.isSupported(name));
            byte[] content = text.getBytes(Charset.forName(name));
            byte[] bom = name.endsWith("BE") ? new byte[]{0, 0, (byte) 0xFE, (byte) 0xFF}
                         : new byte[]{(byte) 0xFF, (byte) 0xFE, 0, 0};
            byte[] original = Arrays.copyOf(bom, content.length + bom.length);
            System.arraycopy(content, 0, original, bom.length, content.length);
            assertEquals(text, RefactoringProvider.decodeText(original, queryCharset(Charset.forName("UTF-32"))));
        }
    }

    @Test
    void bomNormalisationMustNotHideRealContentLoss() {
        byte[] original = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'A'};
        assertThrows(IOException.class, () -> RefactoringProvider.decodeText(original, droppingDecoder(true)));
    }

}
