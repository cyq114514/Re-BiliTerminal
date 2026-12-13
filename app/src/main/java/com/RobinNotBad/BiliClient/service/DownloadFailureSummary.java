package com.RobinNotBad.BiliClient.service;

/** Optional presentation policy; has no effect on task states or transfer behavior. */
public final class DownloadFailureSummary {
    public static final String PREF_KEY = "download_summary_failures";

    private DownloadFailureSummary() {}

    static boolean reportIndividualLinkFailure(boolean summarize) {
        return !summarize;
    }

    static String onTerminalFailure(boolean summarize, int skippedLinkFailures, String terminalMessage) {
        if (!summarize || skippedLinkFailures <= 0) return terminalMessage;
        return terminalMessage + "；另有 " + skippedLinkFailures + " 项下载链接获取失败";
    }
}
