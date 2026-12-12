package com.RobinNotBad.BiliClient.activity.video.local;

import android.app.Dialog;
import android.content.Context;
import android.text.InputType;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.model.DownloadSection;
import com.RobinNotBad.BiliClient.model.LocalVideo;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class LocalListSearch {
    static final String STATE_QUERY = "local_list_search_query";

    interface Apply {
        void accept(String query);
    }

    static void show(Context context, int title, String query, Apply apply) {
        EditText input = new EditText(context);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setHint(R.string.local_list_search_hint);
        input.setText(query);
        input.setSelection(input.length());

        AdaptiveDialog.Builder builder = new AdaptiveDialog.Builder(context)
                .setTitle(title)
                .setView(input)
                .setPositiveButton(R.string.local_list_search, (d, w) ->
                        apply.accept(input.getText().toString().trim()))
                .setNegativeButton(android.R.string.cancel, null);
        if (!query.isEmpty()) {
            builder.setNeutralButton(R.string.local_list_search_clear, (d, w) -> apply.accept(""));
        }
        Dialog dialog = builder.create();
        input.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            apply.accept(input.getText().toString().trim());
            dialog.dismiss();
            return true;
        });
        input.requestFocus();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        dialog.show();
    }

    static ArrayList<LocalVideo> cacheResults(List<LocalVideo> rows, String query) {
        ArrayList<LocalVideo> results = new ArrayList<>();
        String needle = normalize(query);
        for (LocalVideo row : rows) {
            if (row == null) continue;
            if (contains(row.title, needle) || containsPage(row.pageList, needle)) results.add(row);
        }
        return results;
    }

    static ArrayList<DownloadSection> downloadResults(List<DownloadSection> rows, String query) {
        ArrayList<DownloadSection> results = new ArrayList<>();
        String needle = normalize(query);
        for (DownloadSection row : rows) {
            if (row != null && (contains(row.title, needle) || contains(row.child, needle)))
                results.add(row);
        }
        return results;
    }

    private static boolean containsPage(List<String> pages, String needle) {
        if (pages == null) return false;
        for (String page : pages) {
            if (contains(page, needle)) return true;
        }
        return false;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean contains(String value, String needle) {
        return needle.isEmpty() || (value != null && value.toLowerCase(Locale.ROOT).contains(needle));
    }
}
