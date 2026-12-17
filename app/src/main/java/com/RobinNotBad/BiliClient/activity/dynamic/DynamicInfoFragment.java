package com.RobinNotBad.BiliClient.activity.dynamic;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import androidx.annotation.NonNull;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.article.OpusInfoActivity;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.base.BaseFragment;
import com.RobinNotBad.BiliClient.adapter.dynamic.DynamicHolder;
import com.RobinNotBad.BiliClient.model.Dynamic;
import com.RobinNotBad.BiliClient.ui.widget.recycler.ScreenCenterScroll;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;

public class DynamicInfoFragment extends BaseFragment {
    Dynamic dynamic;
    long id;

    public DynamicInfoFragment() {
    }

    public static DynamicInfoFragment newInstance(long id) {
        DynamicInfoFragment fragment = new DynamicInfoFragment();
        Bundle args = new Bundle();
        args.putLong("id", id);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Bundle bundle = getArguments();
        if (bundle == null) return;
        id = getArguments().getLong("id", 0);
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_empty, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        TerminalContext.getInstance().getDynamicById(id)
                .observe(getViewLifecycleOwner(), (dynamicResult) -> dynamicResult.onSuccess((dynamic) -> {
                    this.dynamic = dynamic;
                    initView(view);
                }).onFailure((e) -> {
                }));

    }

    private void initView(View view) {

        ScrollView scrollView = view.findViewById(R.id.scrollView);

        if (SharedPreferencesUtil.getBoolean("ui_landscape", false)) {
            WindowManager windowManager = (WindowManager) view.getContext().getSystemService(Context.WINDOW_SERVICE);
            Display display = windowManager.getDefaultDisplay();
            DisplayMetrics metrics = new DisplayMetrics();
            if (Build.VERSION.SDK_INT >= 17) display.getRealMetrics(metrics);
            else display.getMetrics(metrics);
            int paddings = metrics.widthPixels / 6;
            scrollView.setPadding(paddings, 0, paddings, 0);
        }

        //ScrollView 只允许一个直接子 View：动态卡片与「以图文模式查看」入口都得挂在
        //同一个纵向容器里，否则第二个 addView 直接抛 IllegalStateException 崩掉动态详情页
        LinearLayout contentColumn = new LinearLayout(requireContext());
        contentColumn.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(contentColumn);

        View dynamicView = View.inflate(requireContext(), R.layout.cell_dynamic, contentColumn);
        DynamicHolder holder = new DynamicHolder(dynamicView, (BaseActivity) getActivity(), false);
        holder.showDynamic(requireContext(), dynamic, false);
        View.OnLongClickListener onDeleteLongClick = DynamicHolder.getDeleteListener(requireActivity(), dynamic);
        holder.item_dynamic_delete.setOnLongClickListener(onDeleteLongClick);
        if (dynamic.canDelete) holder.item_dynamic_delete.setVisibility(View.VISIBLE);

        if (dynamic.dynamic_forward != null) {
            Log.e("debug", "有子动态！");
            View childCard = holder.cell_dynamic_child;
            DynamicHolder childHolder = new DynamicHolder(childCard, (BaseActivity) getActivity(), true);
            childHolder.showDynamic(requireContext(), dynamic.dynamic_forward, true);
            childCard.setVisibility(View.VISIBLE);
        }

        //图文/图集动态：卡片模式只有摘要 + 首图，全文与多图原图在文章模式里。
        //纯文字动态不给这个入口（进文章页也会被判定为旧式动态踢回来）
        if (hasRichContent(dynamic)) {
            View entry = View.inflate(requireContext(), R.layout.cell_dynamic_full_entry, contentColumn);
            entry.setOnClickListener(v -> {
                Intent intent = new Intent(requireActivity(), OpusInfoActivity.class);
                intent.putExtra("id", dynamic.dynamicId);
                //标记来源：文章页判定"没有图文正文"时不能再跳回本页，否则两页互踢
                intent.putExtra("fromDynamic", true);
                startActivity(intent);
            });
        }

        scrollView.setFocusable(true);
        scrollView.setFocusableInTouchMode(true);
        scrollView.requestFocus();
        //动态详情正文异步注入，内容就绪后接入屏幕正中滚动（监听自愈重算）
        ScreenCenterScroll.applyScrollView(scrollView);
    }

    /**
     * 这条动态是否有"只有文章模式才看得到"的内容（图文 / 图集）。
     *
     * <p>卡片模式只渲染 {@code desc} 摘要与首图缩略图，图文混排与多图原图都在
     * {@code opus/detail} 的段落里，需要另开文章页。
     */
    private static boolean hasRichContent(Dynamic dynamic) {
        if (dynamic == null || dynamic.major_type == null) return false;
        return "MAJOR_TYPE_OPUS".equals(dynamic.major_type)
                || "MAJOR_TYPE_DRAW".equals(dynamic.major_type);
    }

}