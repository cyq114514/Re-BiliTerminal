package com.RobinNotBad.BiliClient.adapter.dynamic;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ImageSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.constraintlayout.widget.ConstraintSet;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.RobinNotBad.BiliClient.BiliTerminal;
import com.RobinNotBad.BiliClient.R;
import com.RobinNotBad.BiliClient.activity.ImageViewerActivity;
import com.RobinNotBad.BiliClient.activity.base.BaseActivity;
import com.RobinNotBad.BiliClient.activity.message.PrivateMsgActivity;
import com.RobinNotBad.BiliClient.activity.user.FollowUsersActivity;
import com.RobinNotBad.BiliClient.activity.user.MedalWallActivity;
import com.RobinNotBad.BiliClient.activity.user.favorite.FavoriteFolderListActivity;
import com.RobinNotBad.BiliClient.adapter.user.ElectricUserAdapter;
import com.RobinNotBad.BiliClient.api.ElectricApi;
import com.RobinNotBad.BiliClient.api.UserInfoApi;
import com.RobinNotBad.BiliClient.ui.theme.ThemeManager;
import com.RobinNotBad.BiliClient.model.Dynamic;
import com.RobinNotBad.BiliClient.model.ElectricPanel;
import com.RobinNotBad.BiliClient.model.UserInfo;
import com.RobinNotBad.BiliClient.ui.widget.RadiusBackgroundSpan;
import com.RobinNotBad.BiliClient.util.CenterThreadPool;
import com.RobinNotBad.BiliClient.util.GlideUtil;

import com.RobinNotBad.BiliClient.util.CompatUtil;
import com.RobinNotBad.BiliClient.util.MsgUtil;
import com.RobinNotBad.BiliClient.util.SharedPreferencesUtil;
import com.RobinNotBad.BiliClient.util.StringUtil;
import com.RobinNotBad.BiliClient.util.TerminalContext;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import java.util.ArrayList;
import java.util.LinkedHashMap;

//用户信息页专用Adapter 独立出来也是为了做首项不同

public class UserDynamicAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    final Context context;
    final ArrayList<Dynamic> dynamicList;
    final UserInfo userInfo;
    /**
     * 列表为空时是否追加一条「TA 还没有发布过动态」占位。
     * 用户反馈 2026-11-07：空动态时整页只剩一句空态、个人信息（头像是列表第 0 项）也没了。
     */
    private boolean emptyTip = false;

    public UserDynamicAdapter(Context context, ArrayList<Dynamic> dynamicList, UserInfo userInfo) {
        this.context = context;
        this.dynamicList = dynamicList;
        this.userInfo = userInfo;
    }

    public void setEmptyTip(boolean emptyTip) {
        this.emptyTip = emptyTip;
    }

    /** 当前是否还挂着「还没有发布过动态」占位（加载更多 0→N 时要复位并整表刷新） */
    public boolean isEmptyTip() {
        return emptyTip;
    }

    /** 只在列表真的为空时多出来的一条：纯文本占位，放在个人信息卡下面 */
    private static class EmptyHolder extends RecyclerView.ViewHolder {
        EmptyHolder(TextView view) {
            super(view);
        }
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (viewType == 0) {
            View view = LayoutInflater.from(context).inflate(R.layout.cell_user_info, parent, false);
            return new UserInfoHolder(view);
        } else if (viewType == 2) {
            //空态占位：不隐藏列表，个人信息才有地方留在屏幕上
            TextView empty = new TextView(context);
            empty.setGravity(android.view.Gravity.CENTER);
            empty.setTextSize(13f);
            empty.setAlpha(0.7f);
            int pad = (int) (context.getResources().getDisplayMetrics().density * 28);
            empty.setPadding(pad, pad, pad, pad);
            return new EmptyHolder(empty);
        } else {
            View view = LayoutInflater.from(context).inflate(R.layout.cell_dynamic, parent, false);
            return new DynamicHolder(view, (BaseActivity) context, false);
        }
    }

    @SuppressLint("SetTextI18n")
    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof DynamicHolder) {
            int realPosition = position - 1;
            if (realPosition < 0 || realPosition >= dynamicList.size())
                return;

            Dynamic dynamic = dynamicList.get(realPosition);
            if (dynamic == null)
                return;

            DynamicHolder dynamicHolder = (DynamicHolder) holder;
            dynamicHolder.showDynamic(context, dynamic, true);

            if (dynamic.dynamic_forward != null) {
                View childCard = dynamicHolder.cell_dynamic_child;
                if (dynamicHolder.childDynamicHolder == null) {
                    dynamicHolder.childDynamicHolder = new DynamicHolder(childCard, (BaseActivity) context, true);
                }
                dynamicHolder.childDynamicHolder.showDynamic(context, dynamic.dynamic_forward, true);
                dynamicHolder.cell_dynamic_child.setVisibility(View.VISIBLE);
            } else {
                dynamicHolder.cell_dynamic_child.setVisibility(View.GONE);
            }

            View.OnLongClickListener onDeleteLongClick = DynamicHolder.getDeleteListener((Activity) context,
                    dynamicList, dynamic, this);
            dynamicHolder.item_dynamic_delete.setOnLongClickListener(onDeleteLongClick);
            if (dynamic.canDelete)
                dynamicHolder.item_dynamic_delete.setVisibility(View.VISIBLE);
        }
        if (holder instanceof UserInfoHolder) {
            ((UserInfoHolder) holder).bind(context, userInfo);
        }
        if (holder instanceof EmptyHolder) {
            ((TextView) holder.itemView).setText("TA 还没有发布过动态~");
        }
    }

    @Override
    public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
        super.onViewRecycled(holder);
        //复用前清掉“同 URL 跳过加载”的缓存，否则 recycled 的 holder 可能残留上一个动态的头图/配图
        if (holder instanceof DynamicHolder) {
            ((DynamicHolder) holder).clearImageCache();
        }
    }

    @Override
    public int getItemCount() {
        int count = dynamicList != null ? dynamicList.size() + 1 : 1;
        return count + (emptyTip ? 1 : 0);
    }

    @Override
    public int getItemViewType(int position) {
        if (position == 0) return 0;
        if (emptyTip && position == getItemCount() - 1) return 2;
        return 1;
    }

    public static class UserInfoHolder extends RecyclerView.ViewHolder {
        final TextView userName, userFollowings, userLevel, userFans, userMedal, userDesc, userMeta, userNotice, userOfficial,
                exclusiveTipLabel, liveRoomLabel, electricPanelHeader;
        final MaterialCardView exclusiveTip, liveRoom, electricPanel;
        final ImageView userAvatar, officialIcon;
        final TextView uidTv;
        final MaterialButton followBtn, msgBtn, favBtn, contractBtn;
        final RecyclerView electricUserList;
        final View electricPanelDivider, divider;

        boolean notice_expand, desc_expand, electric_expand;

        public UserInfoHolder(@NonNull View itemView) {
            super(itemView);
            userName = itemView.findViewById(R.id.userName);
            userDesc = itemView.findViewById(R.id.userDesc);
            userMeta = itemView.findViewById(R.id.userMeta);
            userNotice = itemView.findViewById(R.id.userNotice);
            userLevel = itemView.findViewById(R.id.userLevel);
            userFans = itemView.findViewById(R.id.userFollowers);
            userMedal = itemView.findViewById(R.id.userMedal);
            userFollowings = itemView.findViewById(R.id.userFollowings);
            userOfficial = itemView.findViewById(R.id.userOfficial);
            exclusiveTip = itemView.findViewById(R.id.exclusiveTip);
            exclusiveTipLabel = itemView.findViewById(R.id.exclusiveTipLabel);
            liveRoom = itemView.findViewById(R.id.liveRoom);
            liveRoomLabel = itemView.findViewById(R.id.liveRoomLabel);
            officialIcon = itemView.findViewById(R.id.officialIcon);
            userAvatar = itemView.findViewById(R.id.userAvatar);
            followBtn = itemView.findViewById(R.id.followBtn);
            msgBtn = itemView.findViewById(R.id.msgBtn);
            favBtn = itemView.findViewById(R.id.favBtn);
            contractBtn = itemView.findViewById(R.id.contractBtn);
            uidTv = itemView.findViewById(R.id.uidText);
            electricPanel = itemView.findViewById(R.id.electricPanel);
            electricPanelHeader = itemView.findViewById(R.id.electricPanelHeader);
            electricUserList = itemView.findViewById(R.id.electricUserList);
            electricPanelDivider = itemView.findViewById(R.id.electricPanelDivider);
            divider = itemView.findViewById(R.id.divider);
            StringUtil.setCopy(userDesc, userNotice);
        }

        public void setFollowed(boolean followed, boolean mutualFollow) {
            //用户反馈（关注前两个按钮靠很近、没对齐，关注后才正常）：msgBtn 原来未关注时
            //用 GONE/INVISIBLE 隐藏，而 favBtn 的约束是 Start_toEndOf(msgBtn)，未关注时
            //收藏夹被拉到贴着关注按钮，看起来"靠很近又没对齐"。
            //测29按用户要求改为**私信常显**：未关注也能私信，两个按钮常驻关注按钮下方；
            //自身/未登录主页的显隐在 bind() 按 mid 决定，不在这里随关注态变。
            //颜色统一走主题强调色（用户反馈"都没有跟随主题色变色"）：关注未关注用主题色，
            //已关注用卡片灰；私信/收藏夹跟随当前主题强调色。原先后两个写死 @color/bili_pink 不跟随主题。
            int primary = ThemeManager.getPrimary();
            followBtn.setBackgroundTintList(ColorStateList.valueOf(followed
                    ? ContextCompat.getColor(itemView.getContext(), R.color.btn_followed_bg)
                    : primary));
            msgBtn.setBackgroundTintList(ColorStateList.valueOf(primary));
            favBtn.setBackgroundTintList(ColorStateList.valueOf(primary));
            int onPrimary = ThemeManager.getOnPrimaryText();
            followBtn.setTextColor(followed ? ThemeManager.getOnSurface() : onPrimary);
            msgBtn.setTextColor(onPrimary);
            favBtn.setTextColor(onPrimary);
            //三态文案：未关注「关注」/ 已关注「已关注」/ 互关「已互关」，与关注列表页口径一致
            if (followed && mutualFollow) followBtn.setText("已互关");
            else if (followed) followBtn.setText("已关注");
            else followBtn.setText("关注");
        }

        @SuppressLint("SetTextI18n")
        public void bind(Context context, UserInfo userInfo) {
            SpannableStringBuilder lvStr = new SpannableStringBuilder("Lv" + userInfo.level);
            lvStr.setSpan(StringUtil.getLevelBadge(context, userInfo), 0, lvStr.length(),
                    Spanned.SPAN_INCLUSIVE_INCLUSIVE);
            if (userInfo.vip_role > 0) {
                LinkedHashMap<Integer, String> vipTypeMap = new LinkedHashMap<>() {
                    {
                        put(1, "月度大会员");
                        put(3, "年度大会员");
                        put(7, "十年大会员");
                        put(15, "百年大会员");
                    }
                };
                lvStr.append("  ").append(vipTypeMap.get(userInfo.vip_role)).append(" ");
                lvStr.setSpan(
                        new RadiusBackgroundSpan(1, (int) context.getResources().getDimension(R.dimen.card_round),
                                Color.WHITE, Color.rgb(207, 75, 95)),
                        ("Lv" + userInfo.level).length() + 1, lvStr.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE);
            }
            this.userLevel.setText(lvStr);
            if (!userInfo.vip_nickname_color.isEmpty())
                this.userName.setTextColor(Color.parseColor(userInfo.vip_nickname_color));
            this.userName.setText(userInfo.name);
            this.userDesc.setText(userInfo.sign);
            //性别 / IP 属地：wbi/acc/info 才返回，隐私设置拿不到就整行隐藏（Holder 复用必须每次重置显隐）
            StringBuilder metaStr = new StringBuilder();
            if (userInfo.sex != null && !userInfo.sex.isEmpty() && !"保密".equals(userInfo.sex)) {
                metaStr.append("性别：").append(userInfo.sex);
            }
            if (userInfo.ipLocation != null && !userInfo.ipLocation.isEmpty()) {
                if (metaStr.length() > 0) metaStr.append(" · ");
                metaStr.append("IP属地：").append(userInfo.ipLocation);
            }
            if (metaStr.length() > 0) {
                this.userMeta.setText(metaStr.toString());
                this.userMeta.setVisibility(View.VISIBLE);
            } else {
                this.userMeta.setVisibility(View.GONE);
            }
            if (!userInfo.notice.isEmpty())
                this.userNotice.setText(userInfo.notice);
            else
                this.userNotice.setVisibility(View.GONE);
            this.uidTv.setText(String.valueOf(userInfo.mid));
            StringUtil.setCopy(this.uidTv);
            StringUtil.setLink(this.userDesc, this.userNotice);
            this.userFans.setText(StringUtil.toWan(userInfo.fans) + "粉丝");
            this.userFans.setOnClickListener(
                    (view) -> view.getContext().startActivity(new Intent(view.getContext(), FollowUsersActivity.class)
                            .putExtra("mode", 1).putExtra("mid", userInfo.mid)));

            this.userMedal.setOnClickListener(
                    (view) -> view.getContext().startActivity(new Intent(view.getContext(), MedalWallActivity.class)
                            .putExtra("mid", userInfo.mid)));

            this.userFollowings.setText(StringUtil.toWan(userInfo.following) + "关注");
            this.userFollowings.setOnClickListener(
                    (view) -> view.getContext().startActivity(new Intent(view.getContext(), FollowUsersActivity.class)
                            .putExtra("mode", 0).putExtra("mid", userInfo.mid)));

            if (userInfo.official != 0) {
                this.officialIcon.setVisibility(View.VISIBLE);
                this.userOfficial.setVisibility(View.VISIBLE);
                String[] official_signs = {"哔哩哔哩不知名UP主", "哔哩哔哩知名UP主", "哔哩哔哩大V达人", "哔哩哔哩企业认证",
                        "哔哩哔哩组织认证", "哔哩哔哩媒体认证", "哔哩哔哩政府认证", "哔哩哔哩高能主播", "社会不知名人士", "社会知名人士"};
                int officialIdx = Math.max(0, Math.min(userInfo.official, official_signs.length - 1));
                this.userOfficial.setText(official_signs[officialIdx]
                        + (userInfo.officialDesc.isEmpty() ? "" : ("\n" + userInfo.officialDesc)));
            } else {
                this.officialIcon.setVisibility(View.GONE);
                this.userOfficial.setVisibility(View.GONE);
            }

            Glide.with(BiliTerminal.context).asDrawable().load(GlideUtil.url(userInfo.avatar))
                    .transition(GlideUtil.getTransitionOptions())
                    .placeholder(R.mipmap.akari)
                    .apply(RequestOptions.circleCropTransform())
                    .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                    .into(this.userAvatar);

            this.userAvatar.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClass(context, ImageViewerActivity.class);
                ArrayList<String> imageList = new ArrayList<>();
                imageList.add(userInfo.avatar);
                intent.putExtra("imageList", imageList);
                context.startActivity(intent);
            });

            if (!userInfo.sys_notice.isEmpty()) {
                this.exclusiveTip.setVisibility(View.VISIBLE);
                SpannableString spannableString = new SpannableString("!:" + userInfo.sys_notice);
                Drawable drawable = StringUtil.getDrawable(context, R.drawable.icon_warning);
                drawable.setBounds(0, 0, 30, 30);
                spannableString.setSpan(new ImageSpan(drawable), 0, 2, Spanned.SPAN_INCLUSIVE_INCLUSIVE);
                this.exclusiveTipLabel.setText(spannableString);
            } else
                this.exclusiveTip.setVisibility(View.GONE);

            if (userInfo.live_room != null) {
                this.liveRoom.setVisibility(View.VISIBLE);
                this.liveRoomLabel.setText(userInfo.live_room.title);
                this.liveRoom.setOnClickListener(
                        view -> TerminalContext.getInstance().enterLiveDetailPage(context, userInfo.live_room.roomid));
            } else
                this.liveRoom.setVisibility(View.GONE);

            long currentMid = SharedPreferencesUtil.getLong(SharedPreferencesUtil.mid, 0);
            if ((userInfo.mid == currentMid) || (currentMid == 0) || (userInfo.mid == 0))
                this.followBtn.setVisibility(View.GONE);
            else
                this.followBtn.setChecked(userInfo.followed);
            this.followBtn.setOnClickListener(btn -> {
                followBtn.setEnabled(false);
                boolean target = !(userInfo.followed);
                //乐观更新：新关注时先按「已关注」显示（是否互关等下次进页面拉到的关系为准）；
                //取关则必然解除互关
                this.setFollowed(target, target && userInfo.mutualFollow);
                CenterThreadPool.run(() -> {
                    try {
                        int result = UserInfoApi.followUser(userInfo.mid, target);
                        String msg;
                        if (result == 0) {
                            userInfo.followed = target;
                            if (!target) userInfo.mutualFollow = false;
                            msg = "操作成功喵~";
                        } else {
                            boolean finalFollowed = userInfo.followed;
                            boolean finalMutual = userInfo.mutualFollow;
                            CenterThreadPool.runOnUiThread(() -> this.setFollowed(finalFollowed, finalMutual));
                            if (result == 22015)
                                msg = "被B站风控系统拦截了\n（无法解决，详见公告）";
                            else
                                msg = "操作失败（原因未知）：" + result;
                        }
                        MsgUtil.showMsg(msg);
                    } catch (Exception e) {
                        MsgUtil.err(e);
                    }
                    CenterThreadPool.runOnUiThread(() -> followBtn.setEnabled(true));
                });
            });

            this.setFollowed(userInfo.followed, userInfo.mutualFollow);

            //测29：私信与收藏夹常驻关注按钮下方。未关注也能私信，所以私信不再随关注态隐藏；
            //只有「自己主页 / 未登录」才隐藏（无法给自己发私信，收藏入口在「我的」页）。
            //holder 复用必须每次显式重设显隐，否则从上一个用户带过来的 GONE 会残留。
            if (userInfo.mid == currentMid || currentMid == 0 || userInfo.mid == 0) {
                this.msgBtn.setVisibility(View.GONE);
            } else {
                this.msgBtn.setVisibility(View.VISIBLE);
            }
            //「收藏夹」只对他人主页显示：自己的收藏入口在「我的」页，避免两套编辑入口
            if (userInfo.mid == currentMid || userInfo.mid == 0) {
                this.favBtn.setVisibility(View.GONE);
            } else {
                this.favBtn.setVisibility(View.VISIBLE);
                this.favBtn.setOnClickListener(view -> {
                    Intent intent = new Intent(view.getContext(), FavoriteFolderListActivity.class);
                    intent.putExtra("mid", userInfo.mid);
                    intent.putExtra("readOnly", true);
                    view.getContext().startActivity(intent);
                });
            }

            this.msgBtn.setOnClickListener(view -> {
                Intent intent = new Intent(context, PrivateMsgActivity.class);
                intent.putExtra("uid", userInfo.mid);
                context.startActivity(intent);
            });

            if (userInfo.mid != currentMid && currentMid != 0 && userInfo.mid != 0 && userInfo.is_follow_display) {
                this.contractBtn.setVisibility(View.VISIBLE);
                ConstraintLayout layout = (ConstraintLayout) itemView;
                ConstraintSet constraintSet = new ConstraintSet();
                constraintSet.clone(layout);
                constraintSet.connect(R.id.divider, ConstraintSet.TOP, R.id.contractBtn, ConstraintSet.BOTTOM);
                constraintSet.applyTo(layout);
                this.contractBtn.setOnClickListener(view -> {
                    contractBtn.setEnabled(false);
                    CenterThreadPool.run(() -> {
                        try {
                            int result = UserInfoApi.addContract(userInfo.mid);
                            String msg;
                            if (result == 0) {
                                msg = "加入成功";
                            } else if (result == 158001) {
                                msg = "不满足条件";
                            } else {
                                msg = "操作失败：" + result;
                            }
                            MsgUtil.showMsg(msg);
                        } catch (Exception e) {
                            MsgUtil.err(e);
                        }
                        CenterThreadPool.runOnUiThread(() -> contractBtn.setEnabled(true));
                    });
                });
            } else {
                this.contractBtn.setVisibility(View.GONE);
                ConstraintLayout layout = (ConstraintLayout) itemView;
                ConstraintSet constraintSet = new ConstraintSet();
                constraintSet.clone(layout);
                constraintSet.connect(R.id.divider, ConstraintSet.TOP, R.id.favBtn, ConstraintSet.BOTTOM);
                constraintSet.applyTo(layout);
            }

            this.userDesc.setOnClickListener(view1 -> {
                if (desc_expand)
                    this.userDesc.setMaxLines(2);
                else
                    this.userDesc.setMaxLines(32);
                desc_expand = !desc_expand;
            });

            this.userNotice.setOnClickListener(view1 -> {
                if (notice_expand)
                    this.userNotice.setMaxLines(2);
                else
                    this.userNotice.setMaxLines(32);
                notice_expand = !notice_expand;
            });

            // 加载充电公示数据
            loadElectricPanel(context, userInfo);

        }

        /**
         * 加载充电公示数据
         */
        private void loadElectricPanel(Context context, UserInfo userInfo) {
            this.electricPanel.setVisibility(View.GONE);

            CenterThreadPool.run(() -> {
                try {
                    ElectricPanel panel = ElectricApi.getElectricPanel(userInfo.mid);

                    if (panel != null && panel.hasData()) {
                        CenterThreadPool.runOnUiThread(() -> {
                            this.electricPanel.setVisibility(View.VISIBLE);

                            // 设置头部文本
                            this.electricPanelHeader.setText("充电公示（本月" + panel.count + "人）");

                            // 设置RecyclerView
                            this.electricUserList.setLayoutManager(new LinearLayoutManager(context));
                            //同向嵌套滚动（适配审计 P2-18）：公示列表嵌在竖向外层列表的头卡里，
                            //手势落在公示区时内层先消费滚动、外层"卡住"。关掉内层嵌套滚动让它
                            //彻底让位给外层（列表是 wrap_content 全量展开，本来也不自己滚）
                            this.electricUserList.setNestedScrollingEnabled(false);
                            ElectricUserAdapter adapter = new ElectricUserAdapter(context, panel.list);
                            this.electricUserList.setAdapter(adapter);

                            // 设置点击展开/收起
                            this.electricPanelHeader.setOnClickListener(v -> {
                                electric_expand = !electric_expand;
                                if (electric_expand) {
                                    this.electricUserList.setVisibility(View.VISIBLE);
                                    this.electricPanelDivider.setVisibility(View.VISIBLE);
                                    CompatUtil.setCompoundDrawablesRelative(
                                            this.electricPanelHeader, 0, 0, R.drawable.arrow_up, 0);
                                } else {
                                    this.electricUserList.setVisibility(View.GONE);
                                    this.electricPanelDivider.setVisibility(View.GONE);
                                    CompatUtil.setCompoundDrawablesRelative(
                                            this.electricPanelHeader, 0, 0, R.drawable.arrow_down, 0);
                                }
                            });
                        });
                    }
                } catch (Exception e) {
                    // 加载失败，不显示充电公示卡片
                    e.printStackTrace();
                }
            });
        }
    }
}
