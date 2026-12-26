package com.RobinNotBad.BiliClient.ui;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Color;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * CI-only Android framework IME for the three synthetic rotary settings editors.
 * This is an actual input method in the separately installed androidTest APK,
 * not a product screen, mock InputConnection, or stock handwriting recognizer.
 * Physical keypad taps edit only its own pending buffer. Only Done changes the
 * actual connected editor; system Back/cancellation never commits the buffer.
 */
public final class RotaryFixtureImeService extends InputMethodService {
    private static final String TARGET = "com.RobinNotBad.BiliClient.re.test";
    private static final String IME_PACKAGE = TARGET + ".test";
    private final StringBuilder pending = new StringBuilder(3);
    private EditText bufferView;
    private TextView header;
    private Button delete, done;
    private final Button[] numbers = new Button[10];
    private int fieldId = View.NO_ID;
    private String original;
    private boolean active;

    private boolean eligible(EditorInfo info) {
        if (Build.VERSION.SDK_INT != 28 || !IME_PACKAGE.equals(getPackageName())
                || info == null || !TARGET.equals(info.packageName)
                || (info.inputType & InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_NUMBER
                || info.fieldId == View.NO_ID) return false;
        try {
            ApplicationInfo app = getPackageManager().getApplicationInfo(TARGET, 0);
            if ((app.flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0) return false;
            Resources target = getPackageManager().getResourcesForApplication(TARGET);
            String name = target.getResourceEntryName(info.fieldId);
            return "rotary_sensitivity_detail_input".equals(name)
                    || "rotary_sensitivity_comment_input".equals(name)
                    || "rotary_sensitivity_general_input".equals(name);
        } catch (PackageManager.NameNotFoundException | Resources.NotFoundException failure) {
            return false;
        }
    }

    private boolean currentEditor() {
        EditorInfo info = getCurrentInputEditorInfo();
        return active && eligible(info) && info.fieldId == fieldId;
    }

    @Override public boolean onEvaluateFullscreenMode() { return eligible(getCurrentInputEditorInfo()); }

    @Override public boolean onEvaluateInputViewShown() {
        return Build.VERSION.SDK_INT == 28 && eligible(getCurrentInputEditorInfo());
    }

    @Override public View onCreateInputView() {
        // Use actual guest dimensions (square Wear API28); no clipping or fixed
        // reference-coordinate injection. The test discovers these real buttons.
        DisplayMetrics metrics = new DisplayMetrics();
        ((WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(metrics);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(22, 29, 34));
        root.setPadding(dp(6), dp(4), dp(6), dp(4));
        root.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(dp(180), metrics.heightPixels - dp(8))));

        header = new TextView(this);
        header.setTextColor(Color.WHITE);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        header.setGravity(Gravity.CENTER);
        root.addView(header, new LinearLayout.LayoutParams(-1, dp(25)));

        // This is the IME's real, local editable text view solely for display and
        // accessibility inspection. It cannot receive focus or launch its own IME.
        bufferView = new EditText(this);
        bufferView.setInputType(InputType.TYPE_CLASS_NUMBER);
        bufferView.setSingleLine(true);
        bufferView.setGravity(Gravity.CENTER);
        bufferView.setTextColor(Color.WHITE);
        bufferView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        bufferView.setFocusable(false);
        bufferView.setFocusableInTouchMode(false);
        bufferView.setClickable(false);
        bufferView.setLongClickable(false);
        bufferView.setCursorVisible(false);
        bufferView.setShowSoftInputOnFocus(false);
        bufferView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        bufferView.setContentDescription("Pending digits");
        root.addView(bufferView, new LinearLayout.LayoutParams(-1, dp(42)));

        for (int row = 0; row < 4; row++) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            root.addView(line, new LinearLayout.LayoutParams(-1, 0, 1f));
            for (int col = 0; col < 3; col++) {
                if (row < 3) {
                    int digit = row * 3 + col + 1;
                    numbers[digit] = key(line, String.valueOf(digit), () -> append(digit));
                } else if (col == 0) {
                    delete = key(line, "Delete", this::deleteDigit);
                } else if (col == 1) {
                    numbers[0] = key(line, "0", () -> append(0));
                } else {
                    done = key(line, "Done", this::commitPending);
                }
            }
        }
        render(null);
        return root;
    }

    private Button key(LinearLayout line, String name, Runnable action) {
        Button button = new Button(this);
        button.setText(name);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, name.length() > 1 ? 14 : 21);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(0, 0, 0, 0);
        button.setContentDescription(name);
        button.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -1, 1f);
        size.setMargins(dp(2), dp(2), dp(2), dp(2));
        line.addView(button, size);
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override public void onStartInput(EditorInfo info, boolean restarting) {
        super.onStartInput(info, restarting);
        if (!eligible(info) || !restarting || fieldId != info.fieldId) reset();
    }

    @Override public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        if (!eligible(info)) {
            reset();
            render("Unsupported editor");
            requestHideSelf(0);
            return;
        }
        // The framework extraction view would update the target directly. Hide
        // it and use the separate buffered fixture editor above instead.
        setExtractViewShown(false);
        if (!currentEditor()) {
            reset();
            fieldId = info.fieldId;
            InputConnection connection = getCurrentInputConnection();
            String text = actualText(connection);
            if (text == null) {
                render("No numeric editor connection");
                return;
            }
            original = text;
            pending.append(text);
            active = true;
        }
        render(null);
    }

    /** Read only a complete 1-3 digit synthetic editor via the actual Android InputConnection. */
    private String actualText(InputConnection connection) {
        if (connection == null || !eligible(getCurrentInputEditorInfo())) return null;
        ExtractedTextRequest request = new ExtractedTextRequest();
        request.hintMaxChars = 4;
        request.hintMaxLines = 1;
        ExtractedText text = connection.getExtractedText(request, 0);
        if (text == null || text.text == null || text.startOffset != 0
                || text.partialStartOffset >= 0 || text.partialEndOffset >= 0) return null;
        String value = text.text.toString();
        return value.matches("[0-9]{1,3}") ? value : null;
    }

    private void append(int digit) {
        if (currentEditor() && pending.length() < 3) pending.append(digit);
        render(null);
    }

    private void deleteDigit() {
        if (currentEditor() && pending.length() > 0) pending.deleteCharAt(pending.length() - 1);
        render(null);
    }

    private void render(String error) {
        if (header == null || bufferView == null) return;
        header.setText(error == null ? "Rotary test input" : error);
        bufferView.setText(pending.toString()); // IME-owned view only; not the target editor.
        boolean enabled = currentEditor();
        for (Button number : numbers) if (number != null)
            number.setEnabled(enabled && pending.length() < 3);
        if (delete != null) delete.setEnabled(enabled && pending.length() > 0);
        if (done != null) done.setEnabled(enabled && pending.length() > 0);
    }

    private void commitPending() {
        if (!currentEditor() || pending.length() == 0) return;
        InputConnection connection = getCurrentInputConnection();
        String value = pending.toString();
        // Fail closed if the underlying app value was modified by another input
        // or focus/session changed. All input is exclusively through this IME.
        if (connection == null || !original.equals(actualText(connection))) {
            reset();
            render("Editor changed");
            return;
        }
        boolean committed;
        connection.beginBatchEdit();
        try {
            committed = connection.setSelection(0, original.length())
                    && connection.commitText(value, 1);
        } finally {
            connection.endBatchEdit();
        }
        if (!committed || !connection.performEditorAction(EditorInfo.IME_ACTION_DONE)) {
            reset();
            render("Commit failed");
            return; // no successful Done/closed receipt possible on this path
        }
        reset();
        requestHideSelf(0);
    }

    private void reset() {
        active = false;
        fieldId = View.NO_ID;
        original = null;
        pending.setLength(0);
    }

    @Override public void onFinishInputView(boolean finishingInput) {
        // Real system Back hides this IME. Never commit on dismissal.
        reset();
        super.onFinishInputView(finishingInput);
    }

    @Override public void onWindowHidden() {
        reset();
        super.onWindowHidden();
    }

    @Override public void onFinishInput() {
        reset();
        super.onFinishInput();
    }
}
