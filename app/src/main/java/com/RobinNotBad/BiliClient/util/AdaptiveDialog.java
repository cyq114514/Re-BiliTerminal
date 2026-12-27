package com.RobinNotBad.BiliClient.util;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.ui.theme.ThemeApplier;
import com.RobinNotBad.BiliClient.ui.theme.UiAlpha;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.radiobutton.MaterialRadioButton;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 自适应弹窗：替代系统 {@code AlertDialog}，解决「应用内把界面大小/字号调大后弹窗被裁」。
 *
 * <p><b>为什么要自己实现</b>：系统 AlertDialog 的布局（appcompat 的
 * {@code abc_alert_dialog_material.xml}）从根到正文全是 {@code wrap_content}，既没有
 * maxHeight 也没有 weight；而窗口尺寸按系统原始屏幕计算，不跟应用内的
 * {@code densityDpi} 覆盖走。于是把「界面大小」调大后，弹窗内容变大、窗口不变，
 * 超出的部分被屏幕直接裁掉——表现为正文看不到结尾、按钮点不到、列表选不到最后几集。
 *
 * <p><b>这里怎么做</b>：窗口宽度固定为屏宽 92%、高度上限为屏高 86%（不用系统的最小宽度
 * 65% 规则）；正文/单选列表按实测高度分配，超过上限交给内部滚动。小屏放大后
 * 单选标题随列表滚动，避免固定标题和按钮挤掉可阅读的选项空间；按钮仍常驻。
 *
 * <p><b>按钮顺序</b>：从左到右依次是 neutral、negative、positive，与系统 AlertDialog 一致。
 * <b>回调顺序</b>：先执行点击回调、再 dismiss。{@code SettingsAdapter} 依赖
 * onDismiss 里"库里的值没变就把开关拨回去"，若先 dismiss 再回调会误判成取消。
 */
public final class AdaptiveDialog {

    /** 窗口宽度占屏幕宽度的比例，两侧各留 4% 给阴影与手指误触 */
    private static final float WIDTH_RATIO = 0.92f;
    /** 窗口高度占屏幕高度的比例，留出状态栏/导航栏余量 */
    private static final float HEIGHT_RATIO = 0.86f;

    private AdaptiveDialog() {
    }

    public static class Builder {

        private final Context context;
        private final Dialog dialog;
        private final View root;
        private final TextView titleView;
        private final TextView messageView;
        private final FrameLayout customContainer;
        private final ScrollView scrollView;
        private final RecyclerView listView;
        private final LinearLayout buttonBar;
        private final List<ButtonSpec> buttons = new ArrayList<>(3);

        private CharSequence title;
        private CharSequence message;
        private boolean cancelable = true;
        /**
         * 点窗口外空白是否关闭。默认读设置（默认 true：保留旧行为，点外部关闭）；
         * 关闭后走底部「关闭/确认」按钮，避免小屏/圆屏点空白误触。
         * 需要单次覆盖的调用方仍可用 {@link #setCanceledOnTouchOutside(boolean)}。
         */
        private boolean canceledOnTouchOutside =
                SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.DIALOG_CANCEL_ON_TOUCH_OUTSIDE, true);
        private String[] items;
        private boolean plainItems;
        private boolean compactControlTitle;
        private boolean fitWatchActions;
        private boolean fitWatchConfirmation;
        private ChoiceAdapter choiceAdapter;
        private int checkedIndex = -1;
        private DialogInterface.OnClickListener itemPickListener;
        private DialogInterface.OnDismissListener dismissListener;
        private DialogInterface.OnCancelListener cancelListener;

        /**
         * 弹窗内容专用 inflater：主题套 {@code Dialog_Adaptive}（MaterialComponents 后代），
         * 但 Factory 沿用 Activity 的（cloneInContext 会复制 Factory2，AppCompat 控件不会被降级）。
         */
        private final LayoutInflater inflater;

        public Builder(@NonNull Context context) {
            //对话框必须挂在 Activity 上，用 Application context 会拿不到 window token
            this.context = unwrapActivity(context);
            this.dialog = new Dialog(this.context, R.style.Dialog_Adaptive);
            //弹窗内容必须用 MaterialComponents 主题 inflate：MaterialCardView / MaterialButton 在构造函数里
            //校验主题链，而播放页与看图页用的是 Theme.NoSwipe（parent = android:Theme.Black），
            //直接用 Activity 主题会抛
            //“The style on this component requires your app theme to be Theme.MaterialComponents”。
            Context themed = new android.view.ContextThemeWrapper(this.context, R.style.Dialog_Adaptive);
            this.inflater = LayoutInflater.from(this.context).cloneInContext(themed);
            this.root = inflater.inflate(R.layout.dialog_adaptive, null);
            this.titleView = root.findViewById(R.id.dialog_title);
            this.messageView = root.findViewById(R.id.dialog_message);
            this.customContainer = root.findViewById(R.id.dialog_custom);
            this.scrollView = root.findViewById(R.id.dialog_scroll);
            this.listView = root.findViewById(R.id.dialog_list);
            this.buttonBar = root.findViewById(R.id.dialog_buttons);
        }

        public Builder setTitle(@Nullable CharSequence title) {
            this.title = title;
            return this;
        }

        public Builder setTitle(@StringRes int titleRes) {
            return setTitle(context.getString(titleRes));
        }

        public Builder setMessage(@Nullable CharSequence message) {
            this.message = message;
            return this;
        }

        public Builder setMessage(@StringRes int messageRes) {
            return setMessage(context.getString(messageRes));
        }

        /** 正文位置放自定义控件（如输入框），与消息文本可同时存在 */
        public Builder setView(@Nullable View view) {
            customContainer.removeAllViews();
            if (view != null) {
                ViewGroup parent = (ViewGroup) view.getParent();
                if (parent != null) parent.removeView(view);
                customContainer.addView(view);
            }
            return this;
        }

        /** Only opt in for a custom touch control which needs a real viewport even at very high zoom. */
        Builder allowScrollingControlTitle(boolean allow) {
            this.compactControlTitle = allow;
            return this;
        }

        /**
         * Opt in for an item-owned action menu on a watch. In a constrained window
         * the title and its one cancel action belong to the same scrollable list.
         * Other setItems callers keep their existing layout and action semantics.
         */
        public Builder fitWatchActions() {
            fitWatchActions = true;
            return this;
        }

        /** Watch Later removal only: preserve translated button labels and full touch areas. */
        public Builder fitWatchConfirmation() {
            fitWatchConfirmation = true;
            return this;
        }

        public Builder setCancelable(boolean cancelable) {
            this.cancelable = cancelable;
            return this;
        }

        /**
         * 点窗口外空白是否关闭。默认读设置（默认 true：保留旧行为，点外部关闭）；
         * 用户可在「设置 → 界面」关闭，关闭后走底部按钮，防小屏/圆屏误触。
         * 单次调用可显式传值覆盖。
         */
        public Builder setCanceledOnTouchOutside(boolean canceledOnTouchOutside) {
            this.canceledOnTouchOutside = canceledOnTouchOutside;
            return this;
        }

        /**
         * 单选列表。点击条目只回调、不自动关闭（与系统 setSingleChoiceItems 行为一致，
         * 由调用方决定是否 dismiss）。
         */
        public Builder setSingleChoiceItems(@Nullable String[] items, int checkedIndex,
                                            @Nullable DialogInterface.OnClickListener listener) {
            this.items = items;
            this.checkedIndex = checkedIndex;
            this.itemPickListener = listener;
            this.plainItems = false;
            return this;
        }

        /**
         * 普通动作列表：没有单选圆点，点一条执行一条。
         *
         * <p>圆屏顶栏的「更多」动作数是 1~3 个，用按钮横排会因卡片变窄把两个汉字挤成两行；
         * 用列表行呈现既清楚又不怕条目多。
         */
        public Builder setItems(@Nullable String[] items,
                                @Nullable DialogInterface.OnClickListener listener) {
            this.items = items;
            this.checkedIndex = -1;
            this.itemPickListener = listener;
            this.plainItems = true;
            return this;
        }

        public Builder setPositiveButton(@Nullable CharSequence text,
                                         @Nullable DialogInterface.OnClickListener listener) {
            return setPositiveButton(text, listener, true);
        }

        /**
         * 正向按钮点击后是否自动关闭。校验失败需要保持弹窗打开（如登录表单为空）时传 false，
         * 由回调在输入有效后自行调用 {@code dialog.dismiss()}。
         */
        public Builder setPositiveButton(@Nullable CharSequence text,
                                         @Nullable DialogInterface.OnClickListener listener,
                                         boolean dismissOnClick) {
            buttons.add(new ButtonSpec(text, 4, DialogInterface.BUTTON_POSITIVE, listener, dismissOnClick));
            return this;
        }

        public Builder setPositiveButton(@StringRes int textRes,
                                         @Nullable DialogInterface.OnClickListener listener) {
            return setPositiveButton(context.getString(textRes), listener);
        }

        public Builder setNegativeButton(@Nullable CharSequence text,
                                         @Nullable DialogInterface.OnClickListener listener) {
            buttons.add(new ButtonSpec(text, 3, DialogInterface.BUTTON_NEGATIVE, listener));
            return this;
        }

        public Builder setNegativeButton(@StringRes int textRes,
                                         @Nullable DialogInterface.OnClickListener listener) {
            return setNegativeButton(context.getString(textRes), listener);
        }

        public Builder setNeutralButton(@Nullable CharSequence text,
                                        @Nullable DialogInterface.OnClickListener listener) {
            buttons.add(new ButtonSpec(text, 2, DialogInterface.BUTTON_NEUTRAL, listener));
            return this;
        }

        public Builder setNeutralButton(@StringRes int textRes,
                                        @Nullable DialogInterface.OnClickListener listener) {
            return setNeutralButton(context.getString(textRes), listener);
        }

        public Builder setOnDismissListener(@Nullable DialogInterface.OnDismissListener listener) {
            this.dismissListener = listener;
            return this;
        }

        public Builder setOnCancelListener(@Nullable DialogInterface.OnCancelListener listener) {
            this.cancelListener = listener;
            return this;
        }

        public Dialog create() {
            bindContent();
            dialog.setContentView(root);
            //弹窗不在 Activity 的 content 树里，透明度要单独应用一次
            UiAlpha.apply(root);
            UiAlpha.installOnLists(root);

            Window window = dialog.getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.setGravity(Gravity.CENTER);
            }
            //统一出现/退出动效；只碰 windowAnimations，不动 applySize 的圆屏几何
            com.RobinNotBad.BiliClient.ui.theme.DialogStyle.apply(dialog);

            dialog.setCancelable(cancelable);
            //默认值来自「设置 → 界面 → 点击弹窗外部关闭」（默认开，保留旧行为）。
            //关闭开关后不点空白关闭，改走底部按钮；无按钮的弹窗由 buildButtons() 自动补「关闭」。
            //单次调用仍可用 setCanceledOnTouchOutside(...) 覆盖。
            dialog.setCanceledOnTouchOutside(canceledOnTouchOutside && cancelable);
            if (dismissListener != null) dialog.setOnDismissListener(dismissListener);
            if (cancelListener != null) dialog.setOnCancelListener(cancelListener);

            applySize();
            return dialog;
        }

        public Dialog show() {
            Dialog d = create();
            d.show();
            if (d.getWindow() != null) {
                com.RobinNotBad.BiliClient.ui.theme.UiFontApplier.apply(
                        d.getWindow().findViewById(android.R.id.content));
            }
            return d;
        }

        // ---------------------------------------------------------------- 内部实现

        private void bindContent() {
            boolean hasTitle = title != null && title.length() > 0;
            titleView.setText(hasTitle ? title : null);
            titleView.setVisibility(hasTitle ? View.VISIBLE : View.GONE);

            boolean listMode = items != null && items.length > 0;

            boolean hasMessage = message != null && message.length() > 0;
            messageView.setText(hasMessage ? message : null);
            messageView.setVisibility(hasMessage ? View.VISIBLE : View.GONE);

            boolean hasCustom = customContainer.getChildCount() > 0;
            customContainer.setVisibility(hasCustom ? View.VISIBLE : View.GONE);

            //正文与列表二选一：列表需要自己的滚动容器，不能再套一层 ScrollView
            scrollView.setVisibility(listMode || (!hasMessage && !hasCustom) ? View.GONE : View.VISIBLE);
            listView.setVisibility(listMode ? View.VISIBLE : View.GONE);
            if (listMode) {
                listView.setLayoutManager(new LinearLayoutManager(context));
                choiceAdapter = new ChoiceAdapter(items, checkedIndex, !plainItems, (position, adapter) -> {
                    checkedIndex = position;
                    //只刷新旧两行：整表 notifyDataSetChanged 在番剧上百集时会把所有可见行重绑一遍，
                    //低端机/手表上点选会有明显顿挫感
                    adapter.select(position);
                    if (itemPickListener != null) itemPickListener.onClick(dialog, position);
                });
                listView.setAdapter(choiceAdapter);
            }

            buildButtons();
        }

        private void buildButtons() {
            buttonBar.removeAllViews();
            //1.4.5：只有列表/自定义内容的弹窗也要留一个常驻「关闭」——
            //原来靠点空白处关闭，小屏与手表上很容易点不到（或被误认为卡住）。
            if (buttons.isEmpty() && cancelable) {
                buttons.add(new ButtonSpec("关闭", 2, DialogInterface.BUTTON_NEUTRAL, null));
            }
            if (buttons.isEmpty()) {
                buttonBar.setVisibility(View.GONE);
                return;
            }
            buttonBar.setVisibility(View.VISIBLE);
//圆屏上按钮宽度只剩 ~107px：13sp+8dp 内边距会把「关闭上报」折成两行。
            //不做竖排（竖排按钮会吃掉正文高度）；改小字号/内边距，让四个汉字在一行内放下。
            Collections.sort(buttons, (a, b) -> Integer.compare(a.order, b.order));

            for (ButtonSpec spec : buttons) {
                if (spec.text == null || spec.text.length() == 0) continue;
                MaterialButton button = (MaterialButton) inflater.inflate(
                        R.layout.button_dialog_text, buttonBar, false);
                //弹窗不在 Activity 的内容树里，强调色按钮需要单独应用一次
                ThemeApplier.apply(button);
                button.setText(spec.text);
                //高度写死：MaterialButton 的 wrap_content 会被 TextButton 的 inset 与
                //padding 叠加压扁，界面放大后文字只剩中间一条
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, Math.max(dp(48), button.getMinHeight()), 1f);
                int gap = dp(4);
                lp.setMargins(gap, 0, gap, 0);
                button.setLayoutParams(lp);
                button.setOnClickListener(v -> {
                    //先回调再关闭：调用方可能在回调里落库，onDismiss 需要看到新值
                    if (spec.listener != null) spec.listener.onClick(dialog, spec.which);
                    if (spec.dismissOnClick) dialog.dismiss();
                });
                buttonBar.addView(button);
            }
        }

        /**
         * 按屏幕可用尺寸定窗口大小。
         *
         * <p>分三步：先把内容区藏起来量出「标题 + 按钮 + 内边距」的固定开销；
         * 再量整张卡片的自然总高；最后总高与上限取小作为窗口高，
         * 并把内容区高度钉成「窗口高 − 固定开销 − 内容区上边距」。
         *
         * <p>注意必须减掉内容区自己的 topMargin：藏起来测量时 GONE 的子项连同
         * margin 一起不参与布局，不减就会让卡片比窗口高出这几 dp，底部按钮被窗口裁掉
         * （dpi 1.6 实测可复现，按钮文字只剩中间一条）。
         */
        private void applySize() {
            Window window = dialog.getWindow();
            if (window == null) return;
            WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;

            DisplayMetrics metrics = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(metrics);
            float widthRatio = WIDTH_RATIO;
            int maxWidth = (int) (metrics.widthPixels * widthRatio);
            int maxHeight = (int) (metrics.heightPixels * HEIGHT_RATIO);
            if (maxWidth <= 0 || maxHeight <= 0) return;

            boolean listMode = items != null && items.length > 0;
            boolean watchActions = fitWatchActions && listMode && plainItems && buttons.size() == 1
                    && buttons.get(0).which == DialogInterface.BUTTON_NEGATIVE;
            boolean watchConfirmation = fitWatchConfirmation && !listMode && buttons.size() == 2
                    && message != null && message.length() > 0;
            boolean roundActions = (watchActions || watchConfirmation) && (ScreenProfile.isRoundScreen(context)
                    || ScreenProfile.isRoundUi(context));
            if (roundActions) {
                // Use the physical safe square, including a little rounding room.
                // A 92%-wide, 86%-tall rectangle cannot fit inside a circular screen.
                int diameter = Math.min(metrics.widthPixels, metrics.heightPixels);
                int safe = diameter - 2 * (RoundGeometry.inscribedInsetPx(diameter)
                        + (watchConfirmation ? physicalDp(metrics, 2) : dp(2)));
                if (safe > 0) {
                    maxWidth = Math.min(maxWidth, safe);
                    maxHeight = Math.min(maxHeight, safe);
                }
            }
            // show() applies the custom font after the ordinary window sizing.
            // This opt-in uses the identical final font *before* its real label measurement.
            if (watchConfirmation) com.RobinNotBad.BiliClient.ui.theme.UiFontApplier.apply(root);
            View content = listMode ? listView : scrollView;
            ViewGroup.LayoutParams lp = content.getLayoutParams();
            int contentMarginTop = lp instanceof ViewGroup.MarginLayoutParams
                    ? ((ViewGroup.MarginLayoutParams) lp).topMargin : 0;

            //1) 固定开销：把内容区藏起来测一次
            int contentVisibility = content.getVisibility();
            content.setVisibility(View.GONE);
            root.measure(exactly(maxWidth), unspecified());
            int chromeHeight = root.getMeasuredHeight();
            int confirmationSlop=watchConfirmation?android.view.ViewConfiguration.get(context).getScaledTouchSlop():0;
            if (watchConfirmation && (roundActions
                    || !confirmationButtonsFit()
                    || maxHeight - chromeHeight - contentMarginTop < Math.max(physicalDp(metrics,48),
                    Math.ceil(messageView.getPaint().getFontSpacing())) + 2*confirmationSlop)) {
                fitConfirmationButtons(metrics, maxWidth);
                root.measure(exactly(maxWidth), unspecified());
                chromeHeight = root.getMeasuredHeight();
                int fullRow = (int)Math.ceil(messageView.getPaint().getFontSpacing());
                for (int i=0;i<buttonBar.getChildCount();i++)
                    fullRow = Math.max(fullRow, buttonBar.getChildAt(i).getMeasuredHeight());
                // A fixed vertical group may leave only a pixel of message or
                // touch-scroll space. Keep the original button objects, order and
                // listeners, but scroll the *entire* group with the message.
                if (maxHeight - chromeHeight - contentMarginTop < fullRow + 2*confirmationSlop) {
                    ViewGroup parent=(ViewGroup)buttonBar.getParent();
                    ViewGroup body=(ViewGroup)messageView.getParent();
                    parent.removeView(buttonBar);
                    LinearLayout.LayoutParams moved=new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
                    moved.topMargin=physicalDp(metrics,2);
                    body.addView(buttonBar,moved);
                    content.setVisibility(contentVisibility);
                    root.measure(exactly(maxWidth),unspecified());
                    arrangeConfirmationButtons(metrics,buttonBar.getMeasuredWidth());
                    content.setVisibility(View.GONE);
                    root.measure(exactly(maxWidth),unspecified());
                    chromeHeight=root.getMeasuredHeight();
                }
            }

            // 240px 表盘放大后，不只要看见一行，还需要空间读完换行的选项。
            // 小窗的单选标题纳入同一个 RecyclerView（不是套第二层滚动）；
            // 借用固定标题的高度，收起装饰留白，但保留常驻取消/关闭按钮。
            int initialSpace = maxHeight - chromeHeight - contentMarginTop;
            boolean compactChoice = listMode && !plainItems && initialSpace < dp(68);
            boolean compactActions = watchActions && (roundActions || initialSpace < dp(68));
            boolean compactControl = compactControlTitle && !listMode && customContainer.getChildCount() > 0
                    && (message == null || message.length() == 0) && initialSpace < dp(68);
            if (compactChoice || compactControl || compactActions) {
                int gap = dp(2);
                root.setPadding(gap, gap, gap, gap);
                View column = (View) titleView.getParent();
                column.setPadding(dp(6), gap, dp(6), gap);
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
                    // API 19/20 的兼容阴影在卡片内部占高度。只在小窗单选 / 显式需要滑动控件的弹窗去掉它，
                    // 给列表让位；保留圆角安全留白、描边和取消按钮原有触控高度。
                    MaterialCardView card = root.findViewById(R.id.dialog_card);
                    card.setCardElevation(0f);
                    card.setMaxCardElevation(0f);
                }
                if (compactActions) {
                    ButtonSpec cancel = buttons.get(0);
                    // Moving the existing cancel action into the list buys one full
                    // row's height. It is still an actual button and Back still works.
                    buttonBar.setVisibility(View.GONE);
                    choiceAdapter.useCompactActions(titleView.getVisibility() == View.VISIBLE ? title : null,
                            cancel.text, () -> {
                                if (cancel.listener != null) cancel.listener.onClick(dialog, cancel.which);
                                dialog.dismiss();
                            });
                } else if (compactChoice) {
                    choiceAdapter.useCompactRows(titleView.getVisibility() == View.VISIBLE ? title : null);
                } else {
                    // Keep the heading but let it scroll rather than squeeze a slider down to one pixel.
                    messageView.setText(title);
                    messageView.setVisibility(title == null || title.length() == 0 ? View.GONE : View.VISIBLE);
                }
                titleView.setVisibility(View.GONE);
                root.measure(exactly(maxWidth), unspecified());
                chromeHeight = root.getMeasuredHeight();
            // 消息和普通动作列表继续使用原本的小屏策略，不改变其他弹窗。
            } else if (!watchConfirmation && contentVisibility != View.GONE && initialSpace < dp(44)) {
                int gap = dp(4);
                root.setPadding(gap, gap, gap, gap);
                View column = (View) titleView.getParent();
                column.setPadding(dp(6), gap, dp(6), gap);
                for (int i = 0; i < buttonBar.getChildCount(); i++) {
                    View button = buttonBar.getChildAt(i);
                    button.setPadding(gap, button.getPaddingTop(), gap, button.getPaddingBottom());
                }
                root.measure(exactly(maxWidth), unspecified());
                chromeHeight = root.getMeasuredHeight();
                if (maxHeight - chromeHeight - contentMarginTop < dp(44)) {
                    titleView.setMaxLines(1);
                    root.measure(exactly(maxWidth), unspecified());
                    chromeHeight = root.getMeasuredHeight();
                }
            }

            //2) 自然总高：内容区按 wrap_content 参与测量（消息型与列表型同一套逻辑，
            //   不再对列表行高做估算——估算偏差正是窗口偏矮的来源）
            content.setVisibility(contentVisibility);
            int naturalHeight;
            if (contentVisibility == View.GONE) {
                naturalHeight = chromeHeight;
            } else {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                content.setLayoutParams(lp);
                // 列表只量到窗口上限，避免在小表上创建整季条目。
                int heightSpec = listMode
                        ? View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST)
                        : unspecified();
                root.measure(exactly(maxWidth), heightSpec);
                naturalHeight = root.getMeasuredHeight();
            }

            int windowHeight = Math.min(naturalHeight, maxHeight);

            //3) 内容区吃掉剩余高度，超出部分内部滚动，按钮永远留在窗口内
            if (contentVisibility != View.GONE) {
                int allowed = windowHeight - chromeHeight - contentMarginTop;
                if (allowed < 1) allowed = 1;
                lp.height = allowed;
                content.setLayoutParams(lp);
            }

            window.setLayout(maxWidth, windowHeight);
            // 测量完成后再请求焦点，避免临时 GONE 丢失表冠目标；自定义输入框保持原焦点。
            if (contentVisibility == View.VISIBLE && (listMode || customContainer.getChildCount() == 0)
                    && com.RobinNotBad.BiliClient.util.RotaryScrollHelper.isRotaryEnabled(context)) {
                content.setFocusableInTouchMode(true);
                content.requestFocus();
            }
        }

        private static int physicalDp(DisplayMetrics real, int dp) {
            return Math.max(1, Math.round(real.density * dp));
        }

        private static CharSequence displayedButtonText(TextView button) {
            return button.getTransformationMethod() == null ? button.getText()
                    : button.getTransformationMethod().getTransformation(button.getText(), button);
        }

        private boolean confirmationButtonsFit() {
            for (int i=0; i<buttonBar.getChildCount(); i++) {
                TextView button=(TextView)buttonBar.getChildAt(i);
                int needed=(int)Math.ceil(android.text.Layout.getDesiredWidth(
                        displayedButtonText(button),button.getPaint()));
                if (needed>button.getMeasuredWidth()-button.getCompoundPaddingLeft()-button.getCompoundPaddingRight()
                        || Math.ceil(button.getPaint().getFontSpacing()) > button.getMeasuredHeight()
                        -button.getCompoundPaddingTop()-button.getCompoundPaddingBottom()) return false;
            }
            return true;
        }

        /** Keep both real actions visible, without shortening translations or reducing type.
         * Measure the actual labels before choosing a horizontal/vertical button arrangement.
         * Only this opted-in confirmation may move its title into the existing scroll content. */
        private void fitConfirmationButtons(DisplayMetrics real,int maxWidth) {
            int gap=physicalDp(real,2);
            root.setPadding(gap,gap,gap,gap);
            ViewGroup column=(ViewGroup)titleView.getParent();
            column.setPadding(physicalDp(real,4),gap,physicalDp(real,4),gap);
            if(Build.VERSION.SDK_INT<21) {
                MaterialCardView card=root.findViewById(R.id.dialog_card);
                card.setCardElevation(0f);
                card.setMaxCardElevation(0f);
            }

            // The full message includes the selected title. Its own scroll area
            // also owns the confirmation heading when vertical space is limited.
            ViewGroup body=(ViewGroup)messageView.getParent();
            if (titleView.getParent()==column && titleView.getVisibility()==View.VISIBLE) {
                column.removeView(titleView);
                titleView.setMaxLines(Integer.MAX_VALUE);
                titleView.setEllipsize(null);
                body.addView(titleView,0,new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            ViewGroup.MarginLayoutParams barParams=(ViewGroup.MarginLayoutParams)buttonBar.getLayoutParams();
            barParams.topMargin=gap;
            buttonBar.setLayoutParams(barParams);
            root.measure(exactly(maxWidth),unspecified());
            arrangeConfirmationButtons(real,buttonBar.getMeasuredWidth());
        }

        private void arrangeConfirmationButtons(DisplayMetrics real,int width) {
            int gap=physicalDp(real,2);
            int floor=physicalDp(real,48);
            int[] needs=new int[buttonBar.getChildCount()];
            int total=0;
            for(int i=0;i<needs.length;i++){
                MaterialButton button=(MaterialButton)buttonBar.getChildAt(i);
                button.setPadding(gap,0,gap,0);
                button.setMinWidth(0);
                button.setMinimumWidth(0);
                button.setMinHeight(floor);
                button.setMinimumHeight(floor);
                button.setAllCaps(false);
                button.setEllipsize(null);
                needs[i]=Math.max(floor,(int)Math.ceil(android.text.Layout.getDesiredWidth(
                        displayedButtonText(button),button.getPaint()))
                        +button.getCompoundPaddingLeft()+button.getCompoundPaddingRight());
                total+=needs[i];
            }
            // On a narrow round confirmation, keep both hit targets on
            // the center line instead of pushing Remove into the lower corner.
            // Preserve the fixed two-button row on wider or rectangular screens.
            boolean round=ScreenProfile.isRoundScreen(context)||ScreenProfile.isRoundUi(context);
            boolean horizontal=total<=width && !(round && width<5*floor);
            buttonBar.setOrientation(horizontal?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
            for(int i=0;i<needs.length;i++){
                MaterialButton button=(MaterialButton)buttonBar.getChildAt(i);
                button.setSingleLine(horizontal);
                button.setHorizontallyScrolling(horizontal);
                button.setEllipsize(null);
                if(!horizontal)button.setMaxLines(Integer.MAX_VALUE);
                int available=Math.max(1,(horizontal?needs[i]:width)
                        -button.getCompoundPaddingLeft()-button.getCompoundPaddingRight());
                android.text.StaticLayout glyphs=new android.text.StaticLayout(
                        displayedButtonText(button),button.getPaint(),available,
                        android.text.Layout.Alignment.ALIGN_CENTER,1f,0f,false);
                int height=Math.max(floor,glyphs.getHeight()+button.getCompoundPaddingTop()
                        +button.getCompoundPaddingBottom()+2*gap);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        horizontal?needs[i]:ViewGroup.LayoutParams.MATCH_PARENT,height,horizontal?1f:0f);
                button.setLayoutParams(lp);
            }
        }

        private int dp(int value) {
            return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
        }
    }

    // ------------------------------------------------------------------ 辅助类

    private static final class ButtonSpec {
        final CharSequence text;
        /** 2=neutral 3=negative 4=positive，仅用于排序 */
        final int order;
        /** 回传给调用方的 which，取系统规定的 BUTTON_POSITIVE/NEGATIVE/NEUTRAL */
        final int which;
        final DialogInterface.OnClickListener listener;
        final boolean dismissOnClick;

        ButtonSpec(CharSequence text, int order, int which, DialogInterface.OnClickListener listener) {
            this(text, order, which, listener, true);
        }

        ButtonSpec(CharSequence text, int order, int which, DialogInterface.OnClickListener listener,
                   boolean dismissOnClick) {
            this.text = text;
            this.order = order;
            this.which = which;
            this.listener = listener;
            this.dismissOnClick = dismissOnClick;
        }
    }

    private interface AdapterPick {
        void onPick(int position, @NonNull ChoiceAdapter adapter);
    }

    private static final class ChoiceAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        private static final int TYPE_CHOICE = 0;
        private static final int TYPE_HEADING = 1;
        private static final int TYPE_FOOTER = 2;

        private final String[] items;
        private final boolean showRadio;
        private final AdapterPick pick;
        private int checked;
        private boolean compactRows;
        private CharSequence scrollingTitle;
        private CharSequence scrollingCancel;
        private Runnable cancelClick;

        ChoiceAdapter(String[] items, int checked, boolean showRadio, AdapterPick pick) {
            this.items = items;
            this.checked = checked;
            this.showRadio = showRadio;
            this.pick = pick;
        }

        // Called during initial measurement, before the dialog window is attached.
        void useCompactRows(@Nullable CharSequence heading) {
            compactRows = true;
            scrollingTitle = heading;
        }

        void useCompactActions(@Nullable CharSequence heading, CharSequence cancel, Runnable onCancel) {
            useCompactRows(heading);
            scrollingCancel = cancel;
            cancelClick = onCancel;
        }

        private int headerCount() {
            return scrollingTitle == null ? 0 : 1;
        }

        @Override
        public int getItemViewType(int position) {
            if (position < headerCount()) return TYPE_HEADING;
            if (scrollingCancel != null && position == headerCount() + items.length) return TYPE_FOOTER;
            return TYPE_CHOICE;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            if (viewType == TYPE_HEADING) {
                HeadingHolder heading = new HeadingHolder(inflater.inflate(R.layout.item_dialog_choice_heading, parent, false));
                if (scrollingCancel != null) {
                    // Match the ordinary video menu title's two-line ellipsis.
                    heading.text.setMaxLines(2);
                    heading.text.setEllipsize(android.text.TextUtils.TruncateAt.END);
                }
                return heading;
            }
            if (viewType == TYPE_FOOTER) {
                MaterialButton button = (MaterialButton) inflater.inflate(R.layout.button_dialog_text, parent, false);
                ThemeApplier.apply(button);
                int min = Math.round(48 * parent.getResources().getDisplayMetrics().density);
                button.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        Math.max(min, button.getMinHeight())));
                button.setText(scrollingCancel);
                button.setOnClickListener(v -> cancelClick.run());
                return new RecyclerView.ViewHolder(button) {};
            }
            Holder holder = new Holder(inflater.inflate(R.layout.item_dialog_choice, parent, false));
            if (compactRows) {
                float density = parent.getResources().getDisplayMetrics().density;
                holder.itemView.setPadding(0, 0, Math.round(4 * density), 0);
                ViewGroup.LayoutParams radioParams = holder.radio.getLayoutParams();
                radioParams.width = Math.round(28 * density);
                holder.radio.setLayoutParams(radioParams);
                int vertical = Math.round(4 * density);
                holder.text.setPadding(0, vertical, 0, vertical);
            }
            return holder;
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder viewHolder, int position) {
            if (viewHolder instanceof HeadingHolder) {
                ((HeadingHolder) viewHolder).text.setText(scrollingTitle);
                return;
            }
            if (getItemViewType(position) == TYPE_FOOTER) return;
            Holder holder = (Holder) viewHolder;
            int choice = position - headerCount();
            holder.text.setText(items[choice]);
            holder.radio.setVisibility(showRadio ? View.VISIBLE : View.GONE);
            holder.radio.setChecked(choice == checked);
            holder.itemView.setOnClickListener(v -> {
                int pos = holder.getAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                pick.onPick(pos - headerCount(), this);
            });
        }

        /**
         * 切换选中项并只刷新受影响的两行。
         *
         * <p>不用 notifyDataSetChanged：它会让 RecyclerView 把所有可见行重新绑定一遍，
         * 而这里实际只变了两行（旧选中取消、新选中打勾）。番剧整季上百集时差别明显。
         */
        void select(int position) {
            int old = checked;
            checked = position;
            if (old == position) return;
            if (old >= 0 && old < items.length) notifyItemChanged(old + headerCount());
            if (position >= 0 && position < items.length) notifyItemChanged(position + headerCount());
        }

        @Override
        public int getItemCount() {
            return items.length + headerCount() + (scrollingCancel == null ? 0 : 1);
        }

        static final class HeadingHolder extends RecyclerView.ViewHolder {
            final TextView text;

            HeadingHolder(@NonNull View itemView) {
                super(itemView);
                text = (TextView) itemView;
            }
        }

        static final class Holder extends RecyclerView.ViewHolder {
            final com.google.android.material.radiobutton.MaterialRadioButton radio;
            final TextView text;

            Holder(@NonNull View itemView) {
                super(itemView);
                radio = itemView.findViewById(R.id.choice_radio);
                text = itemView.findViewById(R.id.choice_text);
            }
        }
    }

    private static int exactly(int size) {
        return View.MeasureSpec.makeMeasureSpec(Math.max(0, size), View.MeasureSpec.EXACTLY);
    }

    private static int unspecified() {
        return View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
    }

    /**
     * 沿 ContextWrapper 链找到 Activity：Dialog 必须用 Activity 的 window token，
     * 而 RecyclerView 的 itemView context、ContextThemeWrapper 都不是 Activity 本身。
     */
    private static Context unwrapActivity(Context context) {
        Context current = context;
        for (int i = 0; i < 8; i++) {
            if (current instanceof Activity) return current;
            if (!(current instanceof ContextWrapper)) break;
            Context base = ((ContextWrapper) current).getBaseContext();
            if (base == null || base == current) break;
            current = base;
        }
        return context;
    }
}
