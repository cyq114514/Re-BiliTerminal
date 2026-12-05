package com.RobinNotBad.BiliClient.event;

/**
 * 网络从断开恢复到可用的 sticky 事件（1.4.4fix #18）。
 *
 * <p>由 {@code NetworkWatcher} 在检测到「断开→恢复」时发出；{@code BaseActivity}
 * 消费后调用 {@code onNetworkRestored()}，列表页据此刷新数据。
 */
public final class NetworkRestoredEvent {
}
