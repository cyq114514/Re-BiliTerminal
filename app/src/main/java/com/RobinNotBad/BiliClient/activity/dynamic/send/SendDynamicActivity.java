package com.RobinNotBad.BiliClient.activity.dynamic.send;

import android.annotation.SuppressLint;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.DatePicker;
import android.widget.EditText;
import android.widget.NumberPicker;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.TimePicker;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.EmoteActivity;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.adapter.dynamic.DynamicHolder;
import com.RobinNotBad.BiliClient.adapter.video.VideoCardHolder;
import com.RobinNotBad.BiliClient.api.DynamicApi;
import com.RobinNotBad.BiliClient.util.DynamicSchedule;
import com.RobinNotBad.BiliClient.api.EmoteApi;
import com.RobinNotBad.BiliClient.api.ImageApi;
import com.RobinNotBad.BiliClient.model.Dynamic;
import com.RobinNotBad.BiliClient.model.VideoInfo;
import com.RobinNotBad.BiliClient.util.AdaptiveDialog;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.PickImageUtil;
import com.RobinNotBad.BiliClient.util.SendGuard;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.RobinNotBad.BiliClient.util.QuickPhrasePicker;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.bumptech.glide.Glide;
import com.google.android.material.card.MaterialCardView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 发送动态输入Activity，直接copy的WriteReplyActivity
 * 换成了ActivityResult
 * （我并不怎么会写）
 * 支持带图（upload_bfs上传后scene=2发布）、转发自动引用、
 * 发布选项（可见范围/评论设置/定时发布）与编辑已有文字动态（editId）。
 */
public class SendDynamicActivity extends BaseActivity {

    private static final int MAX_IMAGE_COUNT = 9;
    private static final String STATE_IMAGES = "send_dynamic.images";
    private static final String STATE_TEXT = "send_dynamic.text";
    private static final String STATE_CURSOR_START = "send_dynamic.cursor_start";
    private static final String STATE_CURSOR_END = "send_dynamic.cursor_end";
    private static final String STATE_PRIVATE = "send_dynamic.private";
    private static final String STATE_CLOSE_COMMENT = "send_dynamic.close_comment";
    private static final String STATE_TIMER = "send_dynamic.timer";
    private static final String STATE_NORMAL_COMPOSE = "send_dynamic.normal_compose";
    private static final String STATE_IN_FLIGHT = "send_dynamic.in_flight";

    EditText editText;
    // The text might also be restored before the asynchronous layout is ready.
    private String pendingText;
    private int pendingCursorStart = -1, pendingCursorEnd = -1;

    private final List<Uri> imageUris = new ArrayList<>();
    private final Map<Uri, ImageApi.UploadedImage> uploadedCache = new HashMap<>();
    private LinearLayout picsLayout;
    private HorizontalScrollView picsPreview;
    private boolean sending = false;
    // The picker is only available for a new, non-forwarded dynamic.
    private boolean normalImageCompose;
    private boolean restoringInFlight;

    //发布选项状态
    private boolean privatePub = false;
    private boolean closeComment = false;
    private Long timerPubTime = null;
    private TextView optVisibilityText, optCommentText, optTimerText;

    //编辑模式（>0时为编辑已有文字动态）
    private long editId = 0;

    private final ActivityResultLauncher<Intent> emoteLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), (result) -> {
        int code = result.getResultCode();
        Intent data = result.getData();
        if (code == RESULT_OK && data != null && data.hasExtra("text")) {
            //表情插入到光标位置，而不是固定追加到文本末尾
            StringUtil.insertAtCursor(editText, data.getStringExtra("text"));
        }
    });

    private final ActivityResultLauncher<Intent> pickImageLauncher =
            PickImageUtil.registerMultiple(this, this::acceptPickedImages);

    /**
     * ActivityResultRegistry can deliver a pending picker result on START before
     * asyncInflate has bound the preview views. The URI list is the source of
     * truth; do not drop a valid selection or build an unattached preview.
     */
    private void acceptPickedImages(List<Uri> uris) {
        if (!normalImageCompose || restoringInFlight || uris == null || uris.isEmpty()) return;
        boolean previewReady = picsLayout != null && picsPreview != null
                && !isFinishing() && !isDestroyed();
        for (Uri uri : uris) {
            if (imageUris.size() >= MAX_IMAGE_COUNT) {
                MsgUtil.showMsg("一次最多带" + MAX_IMAGE_COUNT + "张图喵~");
                break;
            }
            if (uri != null && !imageUris.contains(uri)) {
                imageUris.add(uri);
                if (previewReady) addPicPreview(uri);
            }
        }
        if (previewReady) picsPreview.setVisibility(imageUris.isEmpty() ? View.GONE : View.VISIBLE);
    }

    @SuppressLint("InflateParams")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean normalNow = getIntent().getLongExtra("editId", 0) == 0
                && TerminalContext.getInstance().getForwardContent() == null;
        normalImageCompose = normalNow && (savedInstanceState == null
                || savedInstanceState.getBoolean(STATE_NORMAL_COMPOSE, normalNow));
        restoringInFlight = savedInstanceState != null
                && savedInstanceState.getBoolean(STATE_IN_FLIGHT, false);
        // Restore only a normal, unsent image draft, before the lifecycle can
        // deliver a pending ActivityResult. Edit/forward keep their old path.
        if (normalImageCompose && !restoringInFlight && savedInstanceState != null
                && savedInstanceState.getBoolean(STATE_NORMAL_COMPOSE, false)) {
            ArrayList<Uri> saved = savedInstanceState.getParcelableArrayList(STATE_IMAGES);
            if (saved != null) for (Uri uri : saved) {
                if (imageUris.size() >= MAX_IMAGE_COUNT) break;
                if (uri != null && !imageUris.contains(uri)) imageUris.add(uri);
            }
            pendingText = savedInstanceState.getString(STATE_TEXT);
            pendingCursorStart = savedInstanceState.getInt(STATE_CURSOR_START, -1);
            pendingCursorEnd = savedInstanceState.getInt(STATE_CURSOR_END, -1);
            privatePub = savedInstanceState.getBoolean(STATE_PRIVATE, false);
            closeComment = savedInstanceState.getBoolean(STATE_CLOSE_COMMENT, false);
            if (savedInstanceState.containsKey(STATE_TIMER))
                timerPubTime = savedInstanceState.getLong(STATE_TIMER);
        }
        super.onCreate(savedInstanceState);
        if (restoringInFlight) {
            // An older instance's worker may still complete, or the process
            // may have stopped mid-request. The outcome is not known here;
            // never present that submission as a new sendable draft.
            setResult(RESULT_CANCELED);
            finish();
            MsgUtil.showMsg("上次提交状态未确认，请返回确认后再操作");
            return;
        }

        asyncInflate(R.layout.activity_send_dynamic, (layoutView, resId) -> {

            if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0) {
                setResult(RESULT_CANCELED);
                finish();
                MsgUtil.showMsg("还没有登录喵~");
                return;
            }

            editText = findViewById(R.id.editText);
            MaterialCardView send = findViewById(R.id.send);
            MaterialCardView addPic = findViewById(R.id.addPic);
            MaterialCardView optVisibility = findViewById(R.id.optVisibility);
            MaterialCardView optComment = findViewById(R.id.optComment);
            MaterialCardView optTimer = findViewById(R.id.optTimer);
            optVisibilityText = findViewById(R.id.optVisibilityText);
            optCommentText = findViewById(R.id.optCommentText);
            optTimerText = findViewById(R.id.optTimerText);
            picsPreview = findViewById(R.id.picsPreview);
            picsLayout = findViewById(R.id.picsLayout);

            editId = getIntent().getLongExtra("editId", 0);
            if (editId != 0) {
                //编辑模式：预填原文，仅支持改文字，隐藏图片与发布选项
                editText.setText(getIntent().getStringExtra("editText"));
                addPic.setVisibility(View.GONE);
                optVisibility.setVisibility(View.GONE);
                optComment.setVisibility(View.GONE);
                optTimer.setVisibility(View.GONE);
            }

            FrameLayout extraCard = findViewById(R.id.forwardCard);
            VideoInfo video = null;
            Dynamic forward = null;
            if (TerminalContext.getInstance().getForwardContent() instanceof VideoInfo) {
                video = (VideoInfo) TerminalContext.getInstance().getForwardContent();
            } else if (TerminalContext.getInstance().getForwardContent() instanceof Dynamic) {
                forward = (Dynamic) TerminalContext.getInstance().getForwardContent();
            } else if (TerminalContext.getInstance().getForwardContent() != null) {
                MsgUtil.showMsg("暂不支持转发该类型内容");
                finish();
                return;
            }
            if (forward != null) {
                View childCard = View.inflate(this, R.layout.cell_dynamic, extraCard);
                DynamicHolder holder = new DynamicHolder(childCard, this, false);
                holder.showDynamic(this, forward, false);
            } else if (video != null) {
                VideoCardHolder holder = new VideoCardHolder(LayoutInflater.from(this).inflate(R.layout.cell_video_list, extraCard));
                holder.showVideoCard(video.toCard(), this);
            }
            //转发与编辑场景不支持带图和发布选项，隐藏入口
            boolean normalPublish = normalImageCompose && forward == null && video == null && editId == 0;
            normalImageCompose = normalPublish;
            addPic.setVisibility(normalPublish ? View.VISIBLE : View.GONE);
            optVisibility.setVisibility(normalPublish ? View.VISIBLE : View.GONE);
            optComment.setVisibility(normalPublish ? View.VISIBLE : View.GONE);
            optTimer.setVisibility(normalPublish ? View.VISIBLE : View.GONE);

            // Now the real layout exists. Render selections collected before
            // inflation in their original order, including after a recreation.
            for (Uri uri : imageUris) addPicPreview(uri);
            picsPreview.setVisibility(imageUris.isEmpty() ? View.GONE : View.VISIBLE);
            if (pendingText != null) {
                editText.setText(pendingText);
                if (pendingCursorStart >= 0 && pendingCursorEnd >= 0)
                    editText.setSelection(Math.min(pendingCursorStart, editText.length()),
                            Math.min(pendingCursorEnd, editText.length()));
                pendingText = null;
            }
            optVisibilityText.setText(privatePub ? "仅自己可见" : "所有人可见");
            optCommentText.setText(closeComment ? "关闭评论" : "允许评论");
            if (timerPubTime != null) optTimerText.setText(scheduleLabel(timerPubTime));

            //发布选项：点击切换/选择
            optVisibility.setOnClickListener(view -> {
                privatePub = !privatePub;
                optVisibilityText.setText(privatePub ? "仅自己可见" : "所有人可见");
            });
            optComment.setOnClickListener(view -> {
                closeComment = !closeComment;
                optCommentText.setText(closeComment ? "关闭评论" : "允许评论");
            });
            optTimer.setOnClickListener(view -> {
                if (!sending) showTimerOptions();
            });


            send.setOnClickListener(view -> {
                // 不了解遂直接保留cookie刷新判断了
                if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.cookie_refresh, true)) {
                    if (sending) {
                        MsgUtil.showMsg("正在发送中");
                        return;
                    }
                    if (editId == 0 && !checkSchedule(timerPubTime)) return;
                    String text = editText.getText().toString();
                    if (editId != 0) {
                        //编辑已有动态
                        if (text.isEmpty()) {
                            MsgUtil.showMsg("还没输入内容呢~");
                            return;
                        }
                        //发送缓冲（用户反馈 2026-11-07）：3 秒内同一目标只放行一次
                        if (!SendGuard.tryAcquire("dynamic_edit_" + editId)) return;
                        sending = true;
                        MsgUtil.showMsg("正在保存修改...");
                        CenterThreadPool.run(() -> {
                            try {
                                Set<String> emoteTexts = EmoteApi.getEmoteTexts(EmoteApi.BUSINESS_DYNAMIC);
                                long result = DynamicApi.editDynamic(editId, text, emoteTexts);
                                runOnUiThread(() -> {
                                    if (result != -1) {
                                        setResult(RESULT_OK, new Intent().putExtra("editOk", "1"));
                                        finish();
                                    } else {
                                        sending = false;
                                    }
                                });
                            } catch (Exception e) {
                                runOnUiThread(() -> {
                                    sending = false;
                                    MsgUtil.err(e);
                                });
                            }
                        });
                    } else if (imageUris.isEmpty()) {
                        Intent result = new Intent();
                        // 原神级的传数据
                        Bundle bundle = SendDynamicActivity.this.getIntent().getExtras();
                        if (bundle != null) result.putExtras(bundle);
                        result.putExtra("text", text);
                        result.putExtra("options", buildOptionsJson());
                        setResult(RESULT_OK, result);
                        finish();
                    } else {
                        //发送缓冲（用户反馈 2026-11-07）：3 秒内同一目标只放行一次
                        if (!SendGuard.tryAcquire("dynamic_send")) return;
                        sending = true;
                        final Long scheduledAt = timerPubTime;
                        final String options = buildOptionsJson();
                        MsgUtil.showMsg("正在上传图片...");
                        CenterThreadPool.run(() -> {
                            try {
                                //快照避免上传期间用户移除图片导致并发修改异常
                                List<Uri> toUpload = new ArrayList<>(imageUris);
                                JSONArray pics = new JSONArray();
                                for (Uri uri : toUpload) {
                                    ImageApi.UploadedImage uploaded = uploadedCache.get(uri);
                                    if (uploaded == null) {
                                        ImageApi.PreparedImage prepared = ImageApi.prepareImage(SendDynamicActivity.this, uri);
                                        uploaded = ImageApi.uploadImage(prepared.data, prepared.fileName, prepared.mimeType, ImageApi.BIZ_DYNAMIC);
                                        uploadedCache.put(uri, uploaded);
                                    }
                                    pics.put(uploaded.toDynamicPicJson());
                                }
                                Intent result = new Intent();
                                Bundle bundle = SendDynamicActivity.this.getIntent().getExtras();
                                if (bundle != null) result.putExtras(bundle);
                                result.putExtra("text", text);
                                result.putExtra("pics", pics.toString());
                                result.putExtra("options", options);
                                runOnUiThread(() -> {
                                    if (!checkSchedule(scheduledAt)) {
                                        sending = false;
                                        return;
                                    }
                                    setResult(RESULT_OK, result);
                                    finish();
                                });
                            } catch (Exception e) {
                                runOnUiThread(() -> {
                                    sending = false;
                                    MsgUtil.err("上传图片", e);
                                });
                            }
                        });
                    }
                } else
                    MsgUtil.showDialog("无法发送", "上一次的Cookie刷新失败了，\n您可能需要重新登录以进行敏感操作", -1);
            });

            //没有系统文件选择器的手表/精简 ROM 上 GetContent 会直接抛，统一走安全入口
            addPic.setOnClickListener(view ->
                    PickImageUtil.launchImage(this, pickImageLauncher, MAX_IMAGE_COUNT - imageUris.size()));

            findViewById(R.id.emote).setOnClickListener(view ->
                    emoteLauncher.launch(new Intent(this, EmoteActivity.class).putExtra("from", EmoteApi.BUSINESS_DYNAMIC)));

            //换行按钮：在光标处插入换行符，供没有换行键的软键盘/手表输入使用
            findViewById(R.id.newline).setOnClickListener(view ->
                    StringUtil.insertAtCursor(editText, "\n"));
            findViewById(R.id.quick_phrase).setOnClickListener(view -> {
                if (!sending) QuickPhrasePicker.show(this, editText);
            });
        });
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putBoolean(STATE_NORMAL_COMPOSE, normalImageCompose);
        if (sending || restoringInFlight) {
            outState.putBoolean(STATE_IN_FLIGHT, true);
            super.onSaveInstanceState(outState);
            return;
        }
        if (!normalImageCompose) {
            super.onSaveInstanceState(outState);
            return;
        }
        outState.putParcelableArrayList(STATE_IMAGES, new ArrayList<>(imageUris));
        // Saving may happen while the replacement layout is still pending.
        String text = editText == null ? pendingText : editText.getText().toString();
        if (text != null) outState.putString(STATE_TEXT, text);
        outState.putInt(STATE_CURSOR_START, editText == null ? pendingCursorStart : editText.getSelectionStart());
        outState.putInt(STATE_CURSOR_END, editText == null ? pendingCursorEnd : editText.getSelectionEnd());
        outState.putBoolean(STATE_PRIVATE, privatePub);
        outState.putBoolean(STATE_CLOSE_COMMENT, closeComment);
        if (timerPubTime != null) outState.putLong(STATE_TIMER, timerPubTime);
        super.onSaveInstanceState(outState);
    }

    private String buildOptionsJson() {
        try {
            JSONObject option = DynamicApi.buildPublishOption(privatePub,
                    closeComment ? 1 : null, null, timerPubTime);
            return option.length() > 0 ? option.toString() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private void addPicPreview(Uri uri) {
        int size = ToolsUtil.dp2px(72);
        int margin = ToolsUtil.dp2px(4);

        ImageView imageView = new ImageView(this);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
        params.setMargins(margin, 0, margin, 0);
        imageView.setLayoutParams(params);
        imageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        imageView.setBackgroundColor(Color.argb(0x20, 0x80, 0x80, 0x80));
        imageView.setOnClickListener(view -> {
            if (sending) {
                MsgUtil.showMsg("正在发送中");
                return;
            }
            int index = imageUris.indexOf(uri);
            if (index >= 0) {
                imageUris.remove(index);
                uploadedCache.remove(uri);
                picsLayout.removeView(imageView);
                picsPreview.setVisibility(imageUris.isEmpty() ? View.GONE : View.VISIBLE);
                MsgUtil.showMsg("已移除该图片");
            }
        });
        picsLayout.addView(imageView);
        Glide.with(this).load(uri).override(size).centerCrop().into(imageView);
    }


    @Override
    protected void onDestroy() {
        super.onDestroy();
        TerminalContext.getInstance().setForwardContent(null);
    }

    private void showTimerOptions() {
        String[] choices = {"10 分钟后", "30 分钟后", "1 小时后", "2 小时后",
                "明天中午", "自定义时间", "关闭定时"};
        int[] delayMinutes = {10, 30, 60, 120};
        new AdaptiveDialog.Builder(this)
                .setTitle("定时发布")
                .setItems(choices, (dialog, index) -> {
                    if (index < delayMinutes.length) {
                        applySchedule(System.currentTimeMillis() / 1000L + delayMinutes[index] * 60L);
                    } else if (index == 4) {
                        Calendar tomorrow = Calendar.getInstance();
                        tomorrow.add(Calendar.DAY_OF_MONTH, 1);
                        tomorrow.set(Calendar.HOUR_OF_DAY, 12);
                        tomorrow.set(Calendar.MINUTE, 0);
                        tomorrow.set(Calendar.SECOND, 0);
                        tomorrow.set(Calendar.MILLISECOND, 0);
                        applySchedule(tomorrow.getTimeInMillis() / 1000L);
                    } else if (index == 5) {
                        showTimerDatePicker();
                    } else {
                        timerPubTime = null;
                        optTimerText.setText("定时发布：关");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private boolean applySchedule(long scheduledAt) {
        if (!checkSchedule(scheduledAt)) return false;
        timerPubTime = scheduledAt;
        optTimerText.setText(scheduleLabel(scheduledAt));
        return true;
    }

    private String scheduleLabel(long scheduledAt) {
        String label = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                .format(new java.util.Date(scheduledAt * 1000L));
        return "定时发布：" + label;
    }

    /**
     * 定时发布选择器（适配审计 20261107 P1-5）：原生 DatePickerDialog/TimePickerDialog
     * 不跟应用内 density 覆盖缩放（「界面大小」放大后按钮被顶出屏），圆表四角还会被表圈裁，
     * 且是全站系统弹窗清零后的漏网之鱼。改为 AdaptiveDialog + NumberPicker 自绘。
     * 日期档位按「今天+0..7 天」给出（贴合 B 站 7 天上限）；
     * 「6分钟后～7天内」校验与原实现逐字一致，无效时重开时间选择。
     */
    private void showTimerDatePicker() {
        Calendar now = Calendar.getInstance();
        SimpleDateFormat labelFormat = new SimpleDateFormat("M月d日", Locale.CHINA);
        String[] labels = new String[8];
        for (int i = 0; i < 8; i++) {
            Calendar day = (Calendar) now.clone();
            day.add(Calendar.DAY_OF_MONTH, i);
            labels[i] = labelFormat.format(day.getTime()) + (i == 0 ? "（今天）" : "");
        }
        NumberPicker dayPicker = new NumberPicker(this);
        dayPicker.setMinValue(0);
        dayPicker.setMaxValue(7);
        dayPicker.setDisplayedValues(labels);
        dayPicker.setValue(0);
        dayPicker.setWrapSelectorWheel(false);

        FrameLayout box = new FrameLayout(this);
        FrameLayout.LayoutParams pickerParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.CENTER_HORIZONTAL);
        box.addView(dayPicker, pickerParams);

        new AdaptiveDialog.Builder(this)
                .setTitle("定时发布日期")
                .setView(box)
                .setPositiveButton("下一步", (dialog, which) -> showTimerTimePicker(now, dayPicker.getValue()))
                .setNegativeButton("取消", null)
                .show();
    }

    private void showTimerTimePicker(Calendar now, int dayOffset) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(android.view.Gravity.CENTER);
        NumberPicker hourPicker = new NumberPicker(this);
        hourPicker.setMinValue(0);
        hourPicker.setMaxValue(23);
        hourPicker.setValue(now.get(Calendar.HOUR_OF_DAY));
        NumberPicker minutePicker = new NumberPicker(this);
        minutePicker.setMinValue(0);
        minutePicker.setMaxValue(59);
        minutePicker.setValue(now.get(Calendar.MINUTE));
        LinearLayout.LayoutParams pickerParams = new LinearLayout.LayoutParams(
                ToolsUtil.dp2px(64f), LinearLayout.LayoutParams.WRAP_CONTENT);
        box.addView(hourPicker, pickerParams);
        box.addView(makePickerLabel("时"));
        box.addView(minutePicker, pickerParams);
        box.addView(makePickerLabel("分"));

        new AdaptiveDialog.Builder(this)
                .setTitle("定时发布时间")
                .setView(box)
                .setPositiveButton("确定", (dialog, which) -> {
                    Calendar picked = (Calendar) now.clone();
                    picked.add(Calendar.DAY_OF_MONTH, dayOffset);
                    picked.set(Calendar.HOUR_OF_DAY, hourPicker.getValue());
                    picked.set(Calendar.MINUTE, minutePicker.getValue());
                    picked.set(Calendar.SECOND, 0);
                    picked.set(Calendar.MILLISECOND, 0);
                    long scheduledAt = picked.getTimeInMillis() / 1000L;
                    if (!applySchedule(scheduledAt)) showTimerTimePicker(now, dayOffset);
                })
                .setNegativeButton("上一步", (dialog, which) -> showTimerDatePicker())
                .show();
    }

    private boolean checkSchedule(Long scheduledAt) {
        DynamicSchedule.Status status = DynamicSchedule.validate(scheduledAt, System.currentTimeMillis() / 1000L);
        if (status == DynamicSchedule.Status.TOO_SOON) MsgUtil.showMsg("定时时间至少要在6分钟后");
        if (status == DynamicSchedule.Status.TOO_LATE) MsgUtil.showMsg("定时时间不能超过7天");
        return status == DynamicSchedule.Status.VALID;
    }

    private TextView makePickerLabel(String text) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(14);
        return label;
    }
}
