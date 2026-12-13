package com.RobinNotBad.BiliClient.util;

/** Separates the small-screen About preview from the always-complete copy payload. */
public final class UpdateLogPreview {
    private static final int PREVIEW_COUNT = 3;

    private final int count;
    private final String previewText;
    private final String fullText;

    public UpdateLogPreview(String[] entries) {
        count = entries.length;
        StringBuilder text = new StringBuilder();
        int previewLength = 0;
        for (int i = 0; i < count; i++) {
            text.append('\n').append(i + 1).append(". ").append(entries[i]);
            if (i < PREVIEW_COUNT) previewLength = text.length();
        }
        fullText = text.toString();
        previewText = fullText.substring(0, previewLength);
    }

    public int count() {
        return count;
    }

    public boolean canExpand() {
        return count > PREVIEW_COUNT;
    }

    public String displayedText(boolean expanded) {
        return expanded ? fullText : previewText;
    }

    public String fullText() {
        return fullText;
    }
}
