package com.RobinNotBad.BiliClient.activity.settings.login;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.constraintlayout.widget.Guideline;
import androidx.fragment.app.Fragment;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.SplashActivity;
import com.RobinNotBad.BiliClient.api.CookiesApi;
import com.RobinNotBad.BiliClient.api.LoginApi;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.Logu;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.google.android.material.card.MaterialCardView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Timer;
import java.util.TimerTask;

import okhttp3.Response;

public class QRLoginFragment extends Fragment {
    private ImageView qrImageView;
    private TextView scanStat;
    Bitmap QRImage;
    private Timer timer;
    private volatile int attemptId;
    //UI 线程点击监听与轮询线程都会读写，volatile 保证置位对点击监听立即可见
    volatile boolean need_refresh = false;
    boolean from_setup = false;
    int qrScale = 0;

    public QRLoginFragment() {
    }

    public static QRLoginFragment newInstance(boolean from_setup) {
        Bundle args = new Bundle();
        args.putBoolean("from_setup", from_setup);
        QRLoginFragment fragment = new QRLoginFragment();
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstance) {
        super.onCreate(savedInstance);

        Bundle bundle = getArguments();
        if (bundle != null) from_setup = bundle.getBoolean("from_setup", false);
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_qr_login, container, false);

        qrImageView = view.findViewById(R.id.qrImage);
        scanStat = view.findViewById(R.id.scanStat);

        return view;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        MaterialCardView jump = view.findViewById(R.id.jump);
        jump.setOnClickListener(v -> {
            if (from_setup) startActivity(new Intent(requireContext(), SplashActivity.class));
            stopScanAttempt();
            if (isAdded()) requireActivity().finish();
        });

        MaterialCardView special = view.findViewById(R.id.special);
        special.setOnClickListener(v -> {
            Intent intent = new Intent(requireContext(), SpecialLoginActivity.class);
            intent.putExtra("from_setup", from_setup);
            startActivity(intent);
            stopScanAttempt();
            if (isAdded()) requireActivity().finish();
        });

        qrImageView.setOnClickListener(v -> {
            if (need_refresh) {
                qrImageView.setImageResource(R.mipmap.loading_qr);
                qrImageView.setEnabled(false);
                refreshQrCode();
            } else {
                Guideline guideline_left = view.findViewById(R.id.guideline33);
                Guideline guideline_right = view.findViewById(R.id.guideline34);
                switch (qrScale) {
                    case 0:
                        guideline_left.setGuidelinePercent(0.00f);
                        guideline_right.setGuidelinePercent(1.00f);
                        MsgUtil.showMsg("切换为大二维码");
                        qrScale = 1;
                        break;
                    case 1:
                        guideline_left.setGuidelinePercent(0.30f);
                        guideline_right.setGuidelinePercent(0.70f);
                        MsgUtil.showMsg("切换为小二维码");
                        qrScale = 2;
                        break;
                    case 2:
                        guideline_left.setGuidelinePercent(0.15f);
                        guideline_right.setGuidelinePercent(0.85f);
                        MsgUtil.showMsg("切换为默认大小");
                        qrScale = 0;
                        break;
                }
            }
        });

        if (isAdded()) refreshQrCode();
    }

    @SuppressLint("SetTextI18n")
    public void refreshQrCode() {
        stopScanAttempt();
        int id = attemptId;
        scanStat.setText("正在获取二维码");
        CenterThreadPool.run(() -> {
            try {
                CookiesApi.checkCookies();
                LoginApi.QrLoginAttempt attempt = LoginApi.getLoginQR();
                onCurrentScan(id, () -> {
                    QRImage = attempt.image;
                    qrImageView.setImageBitmap(QRImage);
                    qrImageView.setEnabled(true);
                    need_refresh = false;
                    startLoginDetect(attempt, id);
                });
            } catch (IOException e) {
                showScanRetry(id, "获取二维码失败，请点击上方重试");
            } catch (Exception e) {
                showScanRetry(id, "未获取到二维码，请点击上方重试");
            }
        });
    }

    @Override
    public void onDestroyView() {
        stopScanAttempt();
        super.onDestroyView();
    }

    private void stopScanAttempt() {
        attemptId++;
        if (timer != null) {
            timer.cancel();
            timer = null;
        }
    }

    private boolean isCurrentScan(int id) {
        return attemptId == id && isAdded() && getView() != null;
    }

    private void onCurrentScan(int id, Runnable action) {
        CenterThreadPool.runOnUiThread(() -> {
            if (isCurrentScan(id)) action.run();
        });
    }

    private void showScanRetry(int id, String status) {
        onCurrentScan(id, () -> {
            need_refresh = true;
            qrImageView.setEnabled(true);
            scanStat.setText(status);
        });
    }

    private void startLoginDetect(LoginApi.QrLoginAttempt attempt, int id) {
        if (timer != null) timer.cancel();
        timer = new Timer();
        timer.schedule(new TimerTask() {
            @SuppressLint("SetTextI18n")
            @Override
            public void run() {
                try (Response response = LoginApi.getLoginState(attempt)) {
                    if (!isCurrentScan(id)) {
                        this.cancel();
                        return;
                    }
                    if (response.body() == null) throw new IOException("二维码轮询响应为空");

                    String str = response.body().string();
                    JSONObject loginJson = new JSONObject(str);

                    int code = loginJson.getJSONObject("data").getInt("code");
                    //只打印状态码不打印响应体：成功响应含 refresh_token（长期凭证），不能进日志
                    Logu.v("login_state", "code=" + code);
                    switch (code) {
                        case 86090:
                            onCurrentScan(id, () -> scanStat.setText("已扫描，请在手机上点击登录"));
                            break;
                        case 86101:
                            onCurrentScan(id, () -> scanStat.setText("请使用官方手机端哔哩哔哩扫码登录\n点击二维码可以进行放大和缩小"));
                            break;
                        case 86038:
                            showScanRetry(id, "二维码已失效，点击上方重新获取");
                            this.cancel();
                            break;
                        case 0:
                            this.cancel();
                            onCurrentScan(id, () -> scanStat.setText("正在处理登录……"));

                            android.content.Context context = getContext();
                            if (!isCurrentScan(id) || context == null) return;
                            if (!LoginApi.finishQrLogin(context, attempt, loginJson.optJSONObject("data"), response)) {
                                showScanRetry(id, "登录信息不完整，请重新扫码，或改用密码/短信登录");
                                break;
                            }
                            onCurrentScan(id, () -> requireActivity().finish());
                            break;
                        default:
                            onCurrentScan(id, () -> scanStat.setText("二维码登录API可能变动，\n但你仍然可以尝试扫码登录。\n建议反馈给开发者"));
                            break;
                    }

                } catch (Exception e) {
                    showScanRetry(id, "无法获取二维码信息，点击上方重试");
                    this.cancel();
                }
            }
        }, 500, 1000);
    }
}
