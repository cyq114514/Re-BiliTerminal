package com.RobinNotBad.BiliClient.activity.settings;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.BuildConfig;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.ui.theme.ThemeApplier;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.ScreenProfile;
import com.RobinNotBad.BiliClient.util.SupportSnapshot;

/** The preview is generated on demand in memory; only the Android chooser can hand it off. */
public class SupportSnapshotActivity extends BaseActivity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_simple_text);
        setPageName(getString(R.string.pagename_support_snapshot));
        String snapshot = SupportSnapshot.format(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE,
                Build.VERSION.SDK_INT, getResources().getConfiguration().screenWidthDp,
                ScreenProfile.isRoundScreen(getResources().getConfiguration()), preferredAbi());
        ((TextView) findViewById(R.id.textView)).setText(
                getString(R.string.support_snapshot_preview) + "\n\n" + snapshot);
        ViewGroup column = findViewById(R.id.linearLayout);
        TextView share = (TextView) LayoutInflater.from(this)
                .inflate(R.layout.button_dialog_text, column, false);
        // The shared dialog button layout starts at 0dp width for equal-weight dialog rows.
        ViewGroup.LayoutParams buttonParams = share.getLayoutParams();
        buttonParams.width = ViewGroup.LayoutParams.MATCH_PARENT;
        share.setLayoutParams(buttonParams);
        share.setText(R.string.support_snapshot_share);
        share.setOnClickListener(view -> openChooser(snapshot));
        column.addView(share);
        ThemeApplier.apply(share);
    }

    @SuppressWarnings("deprecation")
    private static String preferredAbi() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            String[] abis = Build.SUPPORTED_ABIS;
            return abis != null && abis.length > 0 ? abis[0] : null;
        }
        return Build.CPU_ABI;
    }

    private void openChooser(String snapshot) {
        try {
            startActivity(Intent.createChooser(createSendIntent(snapshot), getString(R.string.support_snapshot_share)));
        } catch (ActivityNotFoundException | SecurityException ignored) {
            MsgUtil.showMsg(getString(R.string.support_snapshot_no_receiver));
        }
    }

    static Intent createSendIntent(String snapshot) {
        return new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, snapshot);
    }
}
