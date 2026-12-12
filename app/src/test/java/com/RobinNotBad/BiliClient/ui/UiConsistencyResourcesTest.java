package com.RobinNotBad.BiliClient.ui;

import android.app.Application;
import android.content.Context;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import com.RobinNotBad.BiliClient.R;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class UiConsistencyResourcesTest {
    @Test public void webViewUnavailablePageKeepsBothActionsWithoutLoadingWebView() {
        View root = inflate(R.layout.activity_webview_unavailable, R.style.Theme_NoSwipe_AppCompat);
        assertNotNull(root.findViewById(R.id.webview_unavailable_tip));
        assertTrue(root.findViewById(R.id.webview_unavailable_settings) instanceof MaterialButton);
        assertTrue(root.findViewById(R.id.webview_unavailable_back) instanceof MaterialButton);
    }

    @Test public void accountRowsInflateWithTheSharedCardAndEmptyState() {
        assertTrue(inflate(R.layout.item_account, R.style.Theme_BiliClient) instanceof MaterialCardView);
        assertTrue(inflate(R.layout.item_account_add, R.style.Theme_BiliClient) instanceof MaterialCardView);
        TextView empty = (TextView) inflate(R.layout.item_account_empty, R.style.Theme_BiliClient);
        assertEquals(empty.getContext().getString(R.string.account_switch_empty), empty.getText().toString());
    }

    @Test public void shareSheetKeepsLabeledCloseAndSendControls() {
        View root = inflate(R.layout.dialog_share_to_msg, R.style.Theme_BiliClient);
        View close = root.findViewById(R.id.btn_close);
        assertEquals(root.getContext().getString(R.string.share_close), close.getContentDescription());
        assertTrue(root.findViewById(R.id.share_send) instanceof MaterialButton);
    }

    private static View inflate(int layout, int theme) {
        Context context = new ContextThemeWrapper(RuntimeEnvironment.getApplication(), theme);
        return LayoutInflater.from(context).inflate(layout, null);
    }
}
