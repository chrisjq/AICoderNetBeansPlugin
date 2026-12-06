package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

class ExternalToolApprovalsTest {

    @Test
    void parseRoundTrip() {
        ExternalToolApprovals approvals = ExternalToolApprovals.EMPTY
                .withApproval("mod.a", "fp1")
                .withApproval("mod.b", "fp2");

        ExternalToolApprovals parsed = ExternalToolApprovals.parse(approvals.toJson());

        assertEquals(approvals, parsed);
        assertTrue(parsed.isApproved("mod.a", "fp1"));
        assertTrue(parsed.isApproved("mod.b", "fp2"));
    }

    @Test
    void failClosedCases() {
        assertSame(ExternalToolApprovals.EMPTY, ExternalToolApprovals.parse(null));
        assertSame(ExternalToolApprovals.EMPTY, ExternalToolApprovals.parse(""));
        assertSame(ExternalToolApprovals.EMPTY, ExternalToolApprovals.parse("   "));
        assertSame(ExternalToolApprovals.EMPTY, ExternalToolApprovals.parse("{"));
        assertSame(ExternalToolApprovals.EMPTY, ExternalToolApprovals.parse("[]"));
        assertSame(ExternalToolApprovals.EMPTY, ExternalToolApprovals.parse("{\"v\":2,\"modules\":{\"m\":\"fp\"}}"));
        assertSame(ExternalToolApprovals.EMPTY, ExternalToolApprovals.parse("{\"modules\":{\"m\":\"fp\"}}"));
        assertSame(ExternalToolApprovals.EMPTY, ExternalToolApprovals.parse("{\"v\":1,\"modules\":[]}"));
        assertSame(ExternalToolApprovals.EMPTY, ExternalToolApprovals.parse("{\"v\":1,\"modules\":{\"m\":1}}"));
    }

    @Test
    void isApprovedRequiresExactNonEmptyFingerprint() {
        ExternalToolApprovals approvals = ExternalToolApprovals.EMPTY.withApproval("mod.a", "fp1");

        assertTrue(approvals.isApproved("mod.a", "fp1"));
        assertFalse(approvals.isApproved("mod.a", "fp2"));
        assertFalse(approvals.isApproved("mod.a", ""));
        assertFalse(approvals.isApproved("mod.a", null));
        assertFalse(approvals.isApproved("", "fp1"));
        assertFalse(approvals.isApproved(null, "fp1"));
        assertFalse(ExternalToolApprovals.EMPTY.isApproved("mod.a", "fp1"));
    }

    @Test
    void withoutApprovalRemovesOnlyNamedModule() {
        ExternalToolApprovals approvals = ExternalToolApprovals.EMPTY
                .withApproval("mod.a", "fp1")
                .withApproval("mod.b", "fp2")
                .withoutApproval("mod.a");

        assertFalse(approvals.isApproved("mod.a", "fp1"));
        assertTrue(approvals.isApproved("mod.b", "fp2"));
        assertSame(ExternalToolApprovals.EMPTY, ExternalToolApprovals.EMPTY.withoutApproval("mod.a"));
    }
}
