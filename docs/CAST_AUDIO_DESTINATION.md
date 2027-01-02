# 投屏时选择声音出口 / Cast media output

在 Android 主机的媒体设置，或桌面的 **任务栏 → 控制中心 → 媒体声音出口** 中操作。先确认面板显示的是要使用的槽位。

- **投屏端播放**（默认）：保留原有行为。OpalCast 仅在接收端请求音频时传送；原来的全设备/按应用采集范围不变。
- **留在手机**：OpalCast 和 ICCOA CarLink 停止采集、发送投屏音频，画面和输入不受影响。在 Android 中选择手机扬声器、有线耳机，或已配对并支持媒体音频的蓝牙设备。不是把手机静音，也不会改动麦克风、配对状态或系统通话路由。
- 车机若以视频模式开始连接，此次没有协商音轨。选回「投屏端播放」后，请**重新连接 CarLink**。车机必须能在 Wi-Fi 投屏期间独立接收蓝牙媒体；仅支持蓝牙通话、或强制接管媒体输出的车型不能由 App 强制分流。
- Android 14+ 尝试打开[系统媒体输出选择器](https://developer.android.com/reference/android/media/MediaRouter2#showSystemOutputSwitcher())；系统不提供时打开声音或蓝牙设置。出现选择器不等于蓝牙已连接或已开始播放。请在停车时调试。
- AirPlay、CarPlay、Moonlight、系统无线投屏和有线 HDMI 保持各自音频策略；有线外屏仍有原来的扬声器/耳机兼容设置。切换后不会代表用户修改通话路由；断开时回收捕获资源，下一次读取所选槽位。系统选择的个人耳机由系统管理，不在断开时强行切换。

On the Android host, select **Media output** in media settings or the taskbar control center. **Keep on phone** sends only video on supported OpalCast and CarLink sessions. Choose the handset speaker, wired headphones, or a paired media-capable Bluetooth device in Android’s output picker. The preference is per slot. Reconnect CarLink after selecting receiver playback again. Other protocols remain unchanged. This does not guarantee physical Bluetooth playback on every head unit.
