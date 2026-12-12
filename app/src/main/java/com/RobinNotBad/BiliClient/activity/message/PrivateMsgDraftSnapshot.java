package com.RobinNotBad.BiliClient.activity.message;

/** 点发送时冻结的内容；只有同一账户、对话和未编辑的输入才可被成功回包清除。 */
final class PrivateMsgDraftSnapshot {
    final long accountId;
    final long peerId;
    final long revision;
    final String text;
    private final String storedDraft;

    PrivateMsgDraftSnapshot(long accountId, long peerId, long revision, String text, String storedDraft) {
        this.accountId = accountId;
        this.peerId = peerId;
        this.revision = revision;
        this.text = text;
        this.storedDraft = storedDraft;
    }

    static String key(long accountId, long peerId) {
        if (accountId <= 0 || peerId <= 0) return null;
        return "private_msg_draft_v2_" + accountId + "_" + peerId;
    }

    boolean matchesStoredDraft(String currentStoredDraft) {
        return java.util.Objects.equals(storedDraft, currentStoredDraft);
    }

    boolean matchesUnchangedDraft(long accountId, long peerId, long revision, String currentText) {
        return this.accountId == accountId && this.peerId == peerId
                && this.revision == revision && text.equals(currentText);
    }
}
