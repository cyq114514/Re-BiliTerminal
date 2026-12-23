package com.RobinNotBad.BiliClient.adapter;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.reply.WriteReplyActivity;
import com.RobinNotBad.BiliClient.api.ReplyApi;
import com.RobinNotBad.BiliClient.model.Reply;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

import java.util.ArrayList;
import java.util.Arrays;

/** Exercise the real row binding and navigation; no logged-in account, server or reply submission. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class ReplyComposerEntryContractTest {
    private static final long OID = 71007, ROOT = 51003, NEXT = 51007;
    private static final int TYPE = ReplyApi.REPLY_TYPE_ARTICLE; // non-default to catch missing extras
    private ActivityController<Activity> host;
    private Context oldContext;
    private SharedPreferences oldPrefs;
    private FrameLayout screen;

    @Before public void setUp() {
        oldContext = BiliTerminal.context;
        oldPrefs = SharedPreferencesUtil.sharedPreferences;
        host = Robolectric.buildActivity(Activity.class);
        Activity activity = host.get();
        activity.setTheme(R.style.Theme_BiliClient);
        host.setup();
        BiliTerminal.context = activity.getApplicationContext();
        SharedPreferencesUtil.sharedPreferences = activity.getSharedPreferences("reply-entry-contract", 0);
        SharedPreferencesUtil.sharedPreferences.edit().clear().commit();
        screen = new FrameLayout(activity);
        activity.setContentView(screen);
    }

    @After public void tearDown() {
        try {
            if (host != null) host.close();
        } finally {
            SharedPreferencesUtil.sharedPreferences = oldPrefs;
            BiliTerminal.context = oldContext;
        }
    }

    private static Reply row(long id) {
        Reply row = new Reply();
        row.oid = OID;
        row.rpid = id;
        row.sender = new UserInfo();
        row.sender.mid = 41001;
        row.sender.name = "Local author";
        row.message = "Offline comment";
        row.pubTime = "12:00";
        return row;
    }

    private ReplyAdapter adapter(boolean detail, Reply... rows) {
        ReplyAdapter adapter = new ReplyAdapter(host.get(), new ArrayList<>(Arrays.asList(rows)),
                OID, detail ? ROOT : 0, TYPE, 0, 31001);
        adapter.isDetail = detail;
        return adapter;
    }

    private ReplyAdapter.ReplyHolder bind(ReplyAdapter adapter, int position) {
        RecyclerView parent = new RecyclerView(host.get());
        parent.setLayoutManager(new LinearLayoutManager(host.get()));
        ReplyAdapter.ReplyHolder holder = (ReplyAdapter.ReplyHolder)
                adapter.onCreateViewHolder(parent, adapter.getItemViewType(position));
        adapter.onBindViewHolder(holder, position);
        screen.addView(holder.itemView);
        return holder;
    }

    private Intent clickShown(ReplyAdapter.ReplyHolder holder) {
        // performClick() alone happily invokes a GONE view, unlike a user's tap.
        assertTrue("Explicit reply action must be visible", holder.replyBtn.isShown());
        assertTrue("Explicit reply action must have a handler", holder.replyBtn.performClick());
        return shadowOf(host.get()).getNextStartedActivity();
    }

    private static void assertComposer(Intent intent, long root, long parent, int position, String sender) {
        assertNotNull("Reply action must open the composer", intent);
        assertNotNull(intent.getComponent());
        assertEquals(WriteReplyActivity.class.getName(), intent.getComponent().getClassName());
        assertEquals(OID, intent.getLongExtra("oid", -1));
        assertEquals(TYPE, intent.getIntExtra("replyType", -1));
        assertEquals("thread root", root, intent.getLongExtra("rpid", -1));
        assertEquals("immediate parent", parent, intent.getLongExtra("parent", -1));
        assertEquals(position, intent.getIntExtra("pos", -1));
        assertEquals(sender, intent.getStringExtra("parentSender"));
    }

    @Test public void defaultRowOpensWriterButAnonymousWriterFinishes() {
        assertFalse(SharedPreferencesUtil.sharedPreferences.contains(SharedPreferencesUtil.REPLY_LONG_CLICK_MENU));
        Intent next = clickShown(bind(adapter(false, row(ROOT)), 1));
        assertComposer(next, ROOT, ROOT, 0, "");
        try (ActivityController<WriteReplyActivity> writer =
                     Robolectric.buildActivity(WriteReplyActivity.class, next).create()) {
            assertTrue("Signed-out user cannot use the writer", writer.get().isFinishing());
        }
    }

    @Test public void longMenuOpensWriterAndReusedRowRestoresExplicitAction() {
        ReplyAdapter adapter = adapter(false, row(ROOT), row(NEXT));
        ReplyAdapter.ReplyHolder holder = bind(adapter, 1);
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.REPLY_LONG_CLICK_MENU, true);
        adapter.onBindViewHolder(holder, 2);
        assertEquals(View.GONE, holder.replyBtn.getVisibility());
        assertTrue(holder.message.performLongClick());
        Dialog menu = ShadowDialog.getLatestDialog();
        assertNotNull(menu);
        assertTrue(menu.isShowing());
        assertEquals("评论操作", ((TextView) menu.findViewById(R.id.dialog_title)).getText());
        RecyclerView list = menu.findViewById(R.id.dialog_list);
        int exact = View.MeasureSpec.EXACTLY;
        list.measure(View.MeasureSpec.makeMeasureSpec(320, exact), View.MeasureSpec.makeMeasureSpec(480, exact));
        list.layout(0, 0, 320, 480);
        View item = null;
        for (int i = 0; i < list.getChildCount(); i++) {
            View candidate = list.getChildAt(i);
            TextView label = candidate.findViewById(R.id.choice_text);
            if (label != null && "回复".contentEquals(label.getText())) item = candidate;
        }
        assertNotNull("Rendered menu must include a reply option", item);
        assertTrue(item.performClick());
        assertComposer(shadowOf(host.get()).getNextStartedActivity(), NEXT, NEXT, 1, "");
        // AdaptiveDialog plain items invoke the action; only action-bar buttons auto-dismiss.
        menu.dismiss();
        assertFalse(menu.isShowing());
        SharedPreferencesUtil.putBoolean(SharedPreferencesUtil.REPLY_LONG_CLICK_MENU, false);
        adapter.onBindViewHolder(holder, 1); // same holder, different target and mode
        assertComposer(clickShown(holder), ROOT, ROOT, 0, "");
    }

    @Test public void hiddenExplicitActionCannotSatisfyTheEntryProbe() {
        ReplyAdapter.ReplyHolder holder = bind(adapter(false, row(ROOT)), 1);
        holder.replyBtn.setVisibility(View.GONE); // controlled negative example: listener still attached
        AssertionError failure = assertThrows(AssertionError.class, () -> clickShown(holder));
        assertTrue(failure.getMessage().contains("visible"));
        assertNull(shadowOf(host.get()).getNextStartedActivity());
    }

    @Test public void detailChildKeepsThreadRootSeparateFromImmediateParent() {
        Reply child = row(NEXT);
        child.root = ROOT;
        child.parent = ROOT;
        ReplyAdapter adapter = adapter(true, row(ROOT), child);
        // In detail, position 0 is the root row, 1 the "write comment" header, 2 the first child.
        assertComposer(clickShown(bind(adapter, 2)), ROOT, NEXT, 1, child.sender.name);
    }
}
