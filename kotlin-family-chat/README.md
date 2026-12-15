# HearthChat — 家庭加密聊天 + 多人视频 + 主备域名兜底 + 设置内自建网络授权

HearthChat 采用 **「单一统一 Android 客户端（内置设置授权自建网络）」** 3 模块 Kotlin 工程（`shared` / `member-core` / `admin-app`）：

## 核心模块
1. **`:shared`**：统一 E2EE 端到端加密（`AES-256-GCM`）、WebSocket 帧、多人视频房间 DTO（`VideoRoomParticipantDto` / `VideoRoomStateDto`）、主备域名兜底合并与校验工具、N 路 WebRTC 音视频信令，以及 **`HC2:`** 成员一次性授权码与 **`HCA1:`** 主备管理端同步凭据编解码。
2. **`:member-core`**：成员端与本地节点核心库：
   - **免门禁直入界面**：安装打开直接进入主界面（聊天 / 联系人 / AI 工坊 / 设置）；在「设置」中可随时修改个人昵称、开关本机应用锁、管理隐私存储（仅内存聊天 / 定时自动清理）或粘贴一次性 `HC2:` 授权码加入家庭 `tsnet` 网络。
   - **主备域名接收与加密兜底存储**：自动接收并加密保存全套主备 HTTPS 域名；当主域名不可达时，自动按优先级探测备用域名并无缝切换。
   - **多人视频聊天室（WebRTC Mesh）**：支持多位家庭成员（Android 与 Apple Safari 浏览器）同时加入房间进行面对面视频聊天，实时切换麦克风/摄像头并同步在线画面。
   - **Cloudflare 隧道兜底 + 内嵌 Safari H5 门户（`libcloudflared.so` + `/`）**：苹果 iPhone/iPad Safari 浏览器通过授权手机号 + 16 位口令码即可直接登录加密聊天与多人视频通话。
   - **个人端侧多模态 AI 工坊**：按手机内存自动分级下载对话模型（`gemma-3-1b-int4`, `qwen2.5-1.5b-int4`, `qwen2.5-3b-int4`），并内置端侧海报生成与多轨 WAV 音乐合成，全部本机离线生成。
3. **`:admin-app`（HearthChat 统一端 APK，`com.familychat.admin`）**：
   - 普通家庭成员安装即可直接加入他人 `tsnet` 网络使用；
   - 在 **「设置 → 授权自建网络」** 中输入一次性管理端口令码解锁后，即可开启 **自建网络管理中心**（初始化本机唯一主管理员账号、OAuth 一键接入 `tsnet`、签发 `HC2:` 成员码、生成 iPhone Safari 访客 16 位口令、Cloudflare 隧道与多域名兜底、主备角色切换与频道 ACL）。
   - 主控端初始化唯一主账号后即直接占用 1 个名额并登录聊天，且与「成员 `HC2:` 入网」互斥，避免重复创建第二个账号。

---

## CI 自动打包
仓库根目录 `/.github/workflows/build-apks.yml` 与 `/kotlin-family-chat/.github/workflows/build-apks.yml` 会在推送或手动触发时自动交叉编译 `libcloudflared.so` 与 `libhearthtsnet.so`（静态 `linux/arm64` 含 Android DNS 补丁），随后编译签名输出统一端 APK：
- `hearthchat-vX.Y.Z-release.apk`
