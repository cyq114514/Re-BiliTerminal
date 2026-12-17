package com.RobinNotBad.BiliClient.activity.reply;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.util.Pair;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.EmoteActivity;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.api.EmoteApi;
import com.RobinNotBad.BiliClient.api.ImageApi;
import com.RobinNotBad.BiliClient.api.ReplyApi;
import com.RobinNotBad.BiliClient.event.ReplyEvent;
import com.RobinNotBad.BiliClient.model.Reply;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.PickImageUtil;
import com.RobinNotBad.BiliClient.util.SendGuard;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.RobinNotBad.BiliClient.util.QuickPhrasePicker;
import com.RobinNotBad.BiliClient.util.ToolsUtil;
import com.bumptech.glide.Glide;
import com.google.android.material.card.MaterialCardView;

import org.greenrobot.eventbus.EventBus;
import org.json.JSONArray;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class WriteReplyActivity extends BaseActivity {

    private static final int MAX_IMAGE_COUNT = 9;

    private static final Map<Integer, String> msgMap = new HashMap<>() {{
        put(-101, "没有登录or登录信息有误？");
        put(-102, "账号被封禁！");
        put(-509, "请求过于频繁！");
        put(12015, "需要评论验证码...？");
        put(12016, "包含敏感内容！");
        put(12025, "字数过多啦QAQ");
        put(12035, "被拉黑了...");
        put(12051, "重复评论，请勿刷屏！");
    }};

    EditText editText;

    private final List<Uri> imageUris = new ArrayList<>();
    private final Map<Uri, ImageApi.UploadedImage> uploadedCache = new HashMap<>();
    private LinearLayout picsLayout;
    private HorizontalScrollView picsPreview;

    private final ActivityResultLauncher<Intent> emoteLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), (result) -> {
        int code = result.getResultCode();
        Intent data = result.getData();
        if (code == RESULT_OK && data != null && data.hasExtra("text")) {
            //表情插入到光标位置，而不是固定追加到文本末尾
            StringUtil.insertAtCursor(editText, data.getStringExtra("text"));
        }
    });

    private final ActivityResultLauncher<Intent> pickImageLauncher = PickImageUtil.registerMultiple(this, (List<Uri> uris) -> {
        if (uris == null || uris.isEmpty()) return;
        for (Uri uri : uris) {
            if (imageUris.size() >= MAX_IMAGE_COUNT) {
                MsgUtil.showMsg("一次最多带" + MAX_IMAGE_COUNT + "张图喵~");
                break;
            }
            if (!imageUris.contains(uri)) {
                imageUris.add(uri);
                addPicPreview(uri);
            }
        }
        picsPreview.setVisibility(imageUris.isEmpty() ? View.GONE : View.VISIBLE);
    });

    boolean sent = false;
    boolean dontKyPlease = true;

    @SuppressLint("SetTextI18n")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_write_reply);

        if (SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0) == 0) {
            MsgUtil.showMsg("还没有登录喵~");
            finish();
        }

        Intent intent = getIntent();
        long oid = intent.getLongExtra("oid", 0);
        long rpid = intent.getLongExtra("rpid", 0);
        long parent = intent.getLongExtra("parent", 0);
        int replyType = intent.getIntExtra("replyType", ReplyApi.REPLY_TYPE_VIDEO);
        String parentSender = intent.getStringExtra("parentSender");
        int pos = intent.getIntExtra("pos", -1);

        editText = findViewById(R.id.editText);
        MaterialCardView send = findViewById(R.id.send);
        MaterialCardView addPic = findViewById(R.id.addPic);
        picsPreview = findViewById(R.id.picsPreview);
        picsLayout = findViewById(R.id.picsLayout);

        //楼中楼不支持图片评论，只有根评论开放带图入口
        addPic.setVisibility(rpid == 0 ? View.VISIBLE : View.GONE);

        if (parentSender != null && !parentSender.isEmpty()) {
            editText.setText("回复 @" + parentSender + " :");
            editText.setSelection(editText.getText().length());
        }

        send.setOnClickListener(view -> {
            if (SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.cookie_refresh, true)) {
                if (!sent) {
                    String text = editText.getText().toString();
                    if (text.isEmpty() && imageUris.isEmpty()) {
                        MsgUtil.showMsg("还没输入内容呢~");
                        return;
                    }
                    if (checkKy(text) && dontKyPlease) {
                        MsgUtil.showDialog("保护措施……", getString(R.string.reply_dont_ky), 15);
                        dontKyPlease = false;
                        return;
                    }
                    //发送缓冲（用户反馈 2026-11-07）：3 秒内同一页只放行一次，连点直接拒绝
                    if (!SendGuard.tryAcquire("reply")) return;
                    sent = true;
                    boolean finalHasPics = !imageUris.isEmpty();
                    CenterThreadPool.run(() -> {
                        try {
                            JSONArray pictures = null;
                            //上传成功后拿到的图片地址：add 接口返回的 reply 里不一定带 content.pictures，
                            //本地这张卡片要显示图片只能自己补上（服务端数据本身是对的，下拉刷新后依旧是带图评论）
                            List<String> uploadedPicUrls = new ArrayList<>();
                            if (finalHasPics) {
                                MsgUtil.showMsg("正在上传图片...");
                                //快照避免上传期间用户移除图片导致并发修改异常
                                List<Uri> toUpload = new ArrayList<>(imageUris);
                                pictures = new JSONArray();
                                for (Uri uri : toUpload) {
                                    ImageApi.UploadedImage uploaded = uploadedCache.get(uri);
                                    if (uploaded == null) {
                                        ImageApi.PreparedImage prepared = ImageApi.prepareImage(WriteReplyActivity.this, uri);
                                        uploaded = ImageApi.uploadImage(prepared.data, prepared.fileName, prepared.mimeType, ImageApi.BIZ_REPLY);
                                        uploadedCache.put(uri, uploaded);
                                    }
                                    pictures.put(uploaded.toReplyPicJson());
                                    if (uploaded.url != null && !uploaded.url.isEmpty())
                                        uploadedPicUrls.add(uploaded.url);
                                }
                            }
                            Pair<Integer, Reply> result = ReplyApi.sendReply(oid, rpid, parent, text, replyType, pictures);
                            int resultCode = result.first;
                            Reply resultReply = result.second;

                            if (resultCode == 0) {
                                runOnUiThread(() -> MsgUtil.showMsg("发送成功>w<"));
                                if (resultReply == null) {
                                    //服务端返回 code=0 但没带 reply 对象（偶发）：不插本地卡片，
                                    //也不能在这里空指针，把"发送成功"变成一条报错
                                    runOnUiThread(() -> MsgUtil.showMsg("发送成功，下拉刷新即可看到"));
                                    finish();
                                    return;
                                }
                                resultReply.forceDelete = true;
                                resultReply.pubTime = "刚刚";
                                //带图评论：把这次上传的图片挂到本地这条评论上，卡片才能立刻显示缩略图
                                //（add 接口的 reply 里不一定带 content.pictures）
                                if (finalHasPics && !uploadedPicUrls.isEmpty()
                                        && (resultReply.pictureList == null || resultReply.pictureList.isEmpty())) {
                                    resultReply.pictureList = new ArrayList<>(uploadedPicUrls);
                                }
                                //视频评论会被 B 站异步审核：发送返回成功（state=0）但他人暂时看不到
                                //（2026-10-31 实证，详见 ReplyApi.checkReplyVisible 注释）。
                                //延迟几秒以"他人视角"复查一次，不可见就如实提示，避免用户误会评论被吞
                                if (resultReply.rpid > 0) {
                                    final long checkOid = oid;
                                    final int checkType = replyType;
                                    final long checkRoot = rpid;
                                    final long checkRpid = resultReply.rpid;
                                    CenterThreadPool.run(() -> {
                                        try {
                                            Thread.sleep(3000);
                                        } catch (InterruptedException ignored) {
                                            return;
                                        }
                                        if (!ReplyApi.checkReplyVisible(checkOid, checkType, checkRpid, checkRoot)) {
                                            MsgUtil.showMsg("该评论已提交，B 站审核通过后其他人可见");
                                        }
                                    });
                                }
                                EventBus.getDefault().post(new ReplyEvent(1, resultReply, pos, oid));
                                finish();
                            } else {
                                String toast_msg = "评论发送失败：\n" + (msgMap.containsKey(resultCode) ? msgMap.get(resultCode) : resultCode);
                                runOnUiThread(() -> MsgUtil.showMsg(toast_msg));
                                sent = false;
                            }
                        } catch (Exception e) {
                            sent = false;
                            runOnUiThread(() -> MsgUtil.err(e));
                        }
                    });
                } else MsgUtil.showMsg("正在发送中");
            } else
                MsgUtil.showDialog("无法发送", "上一次的Cookie刷新失败了，\n您可能需要重新登录以进行敏感操作", -1);
        });

        //没有系统文件选择器的手表/精简 ROM 上 GetContent 会直接抛，统一走安全入口
        addPic.setOnClickListener(view ->
                PickImageUtil.launchImage(this, pickImageLauncher, MAX_IMAGE_COUNT - imageUris.size()));

        findViewById(R.id.emote).setOnClickListener(view ->
                emoteLauncher.launch(new Intent(this, EmoteActivity.class).putExtra("from", EmoteApi.BUSINESS_REPLY)));

        //换行按钮：在光标处插入换行符，供没有换行键的软键盘/手表输入使用
        findViewById(R.id.newline).setOnClickListener(view ->
                StringUtil.insertAtCursor(editText, "\n"));
        findViewById(R.id.quick_phrase).setOnClickListener(view ->
                QuickPhrasePicker.show(this, editText));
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
            if (sent) {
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

    /**
     * P用没有的保护措施
     *
     * @param str 评论文本
     */
    private boolean checkKy(String str) {
        if (str.contains("哔哩终端")) return true;
        if (str.contains("终端")) {
            return str.contains("表") || str.contains("b站") || str.contains("B站") || str.contains("bili") || str.contains("哔");
        }
        return false;
    }
}
