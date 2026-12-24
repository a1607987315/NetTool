# Telnet / ADB 工具 (NetTool 1.6)

纯 Java、minSdk 26 / targetSdk 34、不用 AndroidX，竖屏手机布局（不再维护老安卓/遥控器）。APK: `~/workspace/your_files/NetTool.apk`（49K，包名 com.nolan.nettool，versionCode 7，与 1.0/1.1 同签名覆盖装保留脚本与设置）

## 流程（先 Telnet 开 ADB，再 ADB 连同一 IP）
1. Telnet 页填盒子 IP、端口 23，连接，按盒子提示登录（用户名/密码在命令框逐行发）。
2. 点快捷按钮「开ADB」：默认命令 `setprop service.adb.tcp.port 5555; stop adbd; start adbd`。
   不同盒子命令不一样，长按快捷按钮可改并保存。另有「开adbd2」`/system/bin/adbd &` 备选。
3. 点「切ADB」：自动带同一 IP、端口 5555 连接 ADB。
4. 首次 ADB 连接盒子屏幕会弹授权确认，点允许（勾选始终允许）。RSA 密钥本机生成保存在 App 私有目录，下次免确认。
5. ADB 页发 shell 命令看输出；快捷 id/型号；「logcat」拉最近 200 行；「装APK」三选一：选文件（推荐，免权限）；输入手机本地路径（如 /sdcard/Download/xxx.apk，相对路径 Download/xxx.apk 自动补 /sdcard/）读取后推送安装；输入盒子已有路径（如 /data/local/tmp/xxx.apk）直接 pm install -r。路径框带常用目录快捷和历史（各存 8 条）。推送显示百分比进度，安装结果看 pm 输出 Success/Failure。

地址历史 Telnet/ADB 共用（点「历史」轮换填入），只存 IP 不存密码。

## 脚本（1.1 新增）
- 脚本区横向列表点选一条（选中蓝底），点「执行」或长按脚本直接执行。
- 执行走当前连接：ADB 已连走 ADB shell（整段 `sh -c '…'`，单引号自动转义）；
  Telnet 已连逐行发送（每行间隔 300ms，跳过空行和 #! 行）；当前页没连但另一边连着就走另一边；
  两边都没连提示先连接。
- 「新建/编辑」改名称+内容，「删除」删选中脚本；存 SharedPreferences，覆盖装保留。
- 「导入」从文件选择器选 .sh/.txt（上限 512KB），确认名称内容后保存；
  「导出」另存为 .sh 文件；「分享」经内置 ContentProvider 分享 .sh 文件。
- 预置 5 条：开ADB5555、查IP、查进程、重启adbd、看logcat尾部（首次运行写入，可改可删）。

## 功能
- Telnet：连接/断开、发命令、输出显示、IAC 协商处理（DO→WONT、WILL→DONT、SB 跳过）。
  1.4 防假连接：TCP 连上不算成功（VPN/代理 TUN 可能拦截假成功），3 秒内收到数据才报已连接；
  没数据发换行探测再等 2 秒，仍无数据报「端口无响应，疑似未开Telnet或被代理拦截」并断开。
  状态分连接中/验证中/已连接/失败，连接中按钮变「取消」。
- ADB：CNXN/AUTH 握手（RSA 签名 + Android 公钥格式）、shell: 命令执行、logcat、sync: 推文件装 APK。
- 界面：竖屏、圆角卡片、分段切换、终端区自适应高度、命令框回车发送、输出可长按复制。

## 装 APK 路径说明（1.5 新增）
- 手机本地路径：Android 11+ 分区存储下，别的 App 下载到 /sdcard/Download 的 APK 路径直读常被系统拦，
  App 会明确提示改用「选文件」（文件选择器授权读取，不受分区存储限制）。Android 10 及以下会请求存储权限。
- 盒子路径：不推送，直接在盒子上 `pm install -r '路径'`，路径单引号转义，空格/引号文件名可处理。
- 选文件与手机路径都经 sync 推到盒子 /data/local/tmp/<文件名>（特殊字符清洗）再安装，覆盖装 -r。

## 验证情况
- 离线模拟测试全过（test/TestMain.java，管道流模拟服务器）：
  Telnet IAC 剥离与协商回复、假 Telnet 服务收发；假 ADB 服务完整握手
  （CNXN→AUTH 签名验签通过→公钥 524 字节 blob→CNXN）、OPEN shell:id 输出与 WRTE 确认。
  注：本机 Java 套接字被环境拦截，故用管道流模拟，未用真实 TCP。
- 1.3 修显示：按钮单行 14dip 短文案（切ADB/开ADB/执行）、脚本操作合并一行（删除/导出/分享进「更多」）、终端区权重占主要高度（minHeight 240dp）、整体压缩间距；编译签名通过、离线测试全过，未真机看显示效果。
- 1.2 编译签名通过（apksigner v2/v3，minSdk 26 故无 v1），证书与 1.1 一致；离线测试重跑全过。
- 1.1 脚本离线测试全过：存储序列化往返（含换行/引号/空格名）、预置 5 条、
  Telnet 逐行拆分、ADB `sh -c` 命令构造并在本机 sh 实际执行验证引号转义、
  导入/导出文件名处理。
- 1.5 离线测试新增：APK 路径规范化（相对补全/去引号/~/）、校验（空/相对/非.apk/换行注入拒绝）、
  远程 tmp 文件名清洗、pm install 命令构造与单引号转义（本机 sh 实跑验证）、Success 判定、路径历史去重/上限。
- 未真机实测：1.5 路径装 APK 在他手机/盒子上的实际读取与安装、真实盒子 Telnet 登录、开 adbd 命令是否适配该盒子、ADB 授权弹窗、
  shell/logcat/装APK 在真机上的表现、脚本在真机 Telnet/ADB 执行、文件导入/导出/分享选择器。
  装APK 的 sync 推文件只做了协议实现，未离线模拟。

## 构建
`./build.sh`（复用 ~/workspace/tools JDK17 + Android SDK，与 CamWall 同方式）

## 端口探测（1.6 新增）
- 连接卡点「探测」：对填的 IP 并发扫常见端口 23,3000,2323,5555,8080,8000,9000,10000,37215,52869（列表可编辑保存，上限 64 个）。
- 以收到数据为准，裸 TCP 通不算（VPN/代理 TUN 假通会标「仅TCP通无回显」）。静默服务依次用换行、HTTP HEAD、ADB CNXN 刺激回显。
- 分类标注：Telnet/shell 有回显、ADB 已开可连（带型号/版本）、ADB 已开需盒子授权确认、HTTP 服务、有数据未知协议、仅TCP通无回显、不通。结果按可用程度排序，点一行自动填端口（ADB 结果自动切 ADB 页）。
- ADB 探测：5555-5565 直接做 ADB 握手（CNXN→CNXN 回复=已开可连读 banner 型号；AUTH token 后用本机密钥签名，仍 AUTH=需授权；回非 ADB 数据=端口通但不是 ADB；无响应/被关=未开）。探测不发公钥，不会在盒子弹窗；真正连接时才弹授权确认。
- 离线测试新增：端口列表解析去重校验、Telnet IAC/login、HTTP、未知数据、ADB CNXN/AUTH 分类、banner 型号版本提取、状态文案。
- 未真机实测：他盒子各端口真实回显分类、代理开启时假通标注、ADB 需授权状态。

## 2.1 假连接修复 + HTTP 推送优先
- ADB 显示已连接但发命令 Broken pipe（假连接）：发送失败立即清连接标志、状态变红，
  自动重连一次并重发（仅命令未执行阶段；已出输出的不重发防重复执行）。
  每条命令独立 shell 流、等 OKAY/CLSE，CLSE 先于 OKAY 视为拒绝并重连重发；
  exec/push/ping 串行化，连点不串流。20 秒保活 ping，断了状态变红。
- 装 APK 改 HTTP 推送优先：手机起临时 HTTP 服务（随机 token 路径、单文件、发完即关），
  盒子经 ADB 或 Telnet shell 用 busybox wget/wget/curl 从手机局域网 IP 下载到
  /data/local/tmp，校验大小后 pm install -r，显示发送进度。HTTP 失败回退 ADB sync 推送。
  老盒子 adbd 易断，sync/shell-cat 都 Broken pipe 时 HTTP 最稳；前提手机与盒子同局域网、
  盒子能访问手机 IP（关手机代理/VPN 的局域网拦截）。
- 离线测试 139 项全过：新增断链自动重连重发（状态绿→红→绿）、CLSE 拒绝重连、
  保活 ping、HTTP 服务字节一致/错 token 404/下载命令链/IP 挑选。

## 2.2 在线更新
- 启动自动检查（可关）+ 点右上角版本号手动检查（2.3 起去掉底部「更新」按钮，版本号点击区域加大），拉 GitHub Releases
  `releases/latest/download/update.json`（versionCode/versionName/apkUrl/sha256）。
- 有新版弹窗确认后下载 APK，校验 sha256 + 包名 + 签名证书与当前版本一致，
  才拉起系统安装器覆盖升级；未授权「安装未知应用」会跳设置页。
- 自动检查开关在「更新」弹窗里，存 SharedPreferences。
- 离线测试新增 update.json 解析/isNewer/sha256/拒绝 http 与坏 sha。
