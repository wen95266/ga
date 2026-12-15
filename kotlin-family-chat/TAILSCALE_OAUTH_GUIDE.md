# Tailscale 控制台配置 OAuth Client 与 ACL 完整教程（HearthChat 自建网络专用）

本教程面向需要在 **HearthChat 统一客户端** 内「设置 → 授权自建网络」开启家庭主节点的用户，按以下步骤在 Tailscale 官网控制台完成一次性配置后，即可实现：
- 管理端本机持久接入 `tsnet` 加密专网（无需再输入 `HC2:`）；
- 为家人签发 **一次性 `HC2:` 入网授权码**（仅包含 `tsnet` 接入凭证，**不依赖提前购买/绑定隧道域名**）；
- 家人安装同一 HearthChat APK 后在「设置」粘贴即静默入网；管理端日后配置好 Cloudflare 隧道与 HTTPS 域名后，会**自动通过 `tsnet` 专线在后台把域名下发给所有在线成员端加密保存**，作为断线兜底；
- 管理端随时在线监控与一键踢出成员设备。

---

## 第 1 步：登录 Tailscale 控制台并配置 ACL 底座（必须先做）

> ⚠️ **顺序很重要**：必须先在 ACL 中定义好 `tag:hearth-admin` 和 `tag:hearth-member` 的 `tagOwners`，否则下一步创建 OAuth Client 时无法选择这两个标签。

1. 打开浏览器登录 Tailscale 官方控制台：[https://login.tailscale.com/admin](https://login.tailscale.com/admin)
2. 点击顶部导航栏的 **Access controls**（访问控制列表）。
3. 在 JSON 策略编辑器中，确认或替换为以下配置（也可后续在管理端 App 内点击「下发 ACL」自动写入）：

```json
{
  "tagOwners": {
    "tag:hearth-admin": ["autogroup:admin", "tag:hearth-admin"],
    "tag:hearth-member": ["autogroup:admin", "tag:hearth-admin"]
  },
  "acls": [
    {
      "action": "accept",
      "src": ["tag:hearth-admin", "tag:hearth-member"],
      "dst": ["tag:hearth-admin:*", "tag:hearth-member:*"]
    },
    {
      "action": "accept",
      "src": ["autogroup:member"],
      "dst": ["tag:hearth-admin:*", "tag:hearth-member:*"]
    }
  ],
  "autoApprovers": {
    "exitNode": ["tag:hearth-admin"]
  }
}
```

4. 点击右下角 **Save** 保存策略。

---

## 第 2 步：创建 OAuth Client（推荐，永久有效不过期）

1. 在 Tailscale 控制台点击顶部 **Settings** → 左侧菜单 **OAuth clients**。
2. 点击 **Generate OAuth client...**。
3. **Description（备注）** 填写便于识别的名称，例如：`HearthChat Admin Controller`。
4. **Scopes（权限范围）** 按如下勾选：
   - **Auth Keys (`auth_keys`)**：勾选 **Write**（用于替家人自动生成一次性 `tskey-auth-...` 入网码）。
   - **Devices (`devices`)**：勾选 **Read** 与 **Write**（用于拉取在线节点列表及一键踢出成员设备）。
   - **Policy File (`policy_file`)**：建议勾选 **Read** 与 **Write**（允许在管理端 App 内直接一键推送/校准 ACL）。
5. **Tags（关键必填项！）**：
   - 在 **Tags** 下拉框中务必勾选 **`tag:hearth-admin`**。
   - *原理说明*：Tailscale 规定由 OAuth Client 签发的节点密钥，其标签必须属于该 OAuth Client 拥有的 Tag 管辖范围；我们在第 1 步已经把 `tag:hearth-member` 的所有者设为 `tag:hearth-admin`，因此给 OAuth Client 绑定 `tag:hearth-admin` 后，它才能合法签发带 `tag:hearth-member` 的一次性成员密钥。
6. 点击 **Generate client**。
7. 页面会立即弹出 **Client ID** 与 **Client secret**：
   - ⚠️ **Client secret 仅显示这一次**，请立即复制保存，勿泄露给外人。

---

## 第 3 步：在管理端 App 填入凭据并接入管理端本机 `tsnet`

1. 打开手机上的 **HearthChat**，进入 **「设置 → 授权自建网络 → 成员与授权」** 页签：
   - **Tailnet 名称**：默认保留 **`-`**（自动匹配当前 OAuth 所属 Tailnet）；
   - **OAuth Client ID** / **OAuth Client Secret**：分别粘贴第 2 步保存的凭据；
   - **自建 Headscale Control URL**：使用官方 Tailscale 请留空；
   - 点击 **「保存凭据」**（加密存入 Android Keystore），需要时可点 **「下发 ACL」** 校验权限连通性。
2. 进入 **「组网与设备」** 页签，让管理员本机加入 `tsnet`：
   - **方式 A（最省心，一键自动接入）**：直接点击 **「OAuth 一键接入」**，自动调用刚刚配好的 OAuth 签发一个带 `tag:hearth-admin` 的单次密钥并接入 `tsnet`。
   - **方式 B（手动生成 Auth Key）**：在 Tailscale 控制台 **Settings → Keys → Generate auth key...**，打开 **Tags** 并选择 **`tag:hearth-admin`**（建议关闭 Reusable），复制生成的 `tskey-auth-...` 粘贴到 **「管理节点 AuthKey」** 后点击 **「AuthKey 接入」**。
3. 等待几秒看到状态变为 **`已连接 · 100.x.x.x`** 后，节点身份会持久化保存在本机 `tsnet_state` 目录，后续重启 App 自动重连，无需再输入 Auth Key，也绝不会占用额外 `HC2:` 成员名额。

---

## 第 4 步：签发纯 `tsnet` 一次性授权码，后续域名自动后台下发

1. 在管理中心 **「成员与授权」** 点击 **「签发单次 tsnet 入网码」**。
   - 系统会调用 Tailscale API 自动创建一个 `reusable: false`、`preauthorized: true`、`tags: ["tag:hearth-member"]` 的一次性 AuthKey，连同当前主节点的 `tsnet` 地址一起编码为 `HC2:` 授权码文本（**此时即使还没注册隧道和域名也可直接发给家人入网**）。
2. 家人安装 **HearthChat** 后，在 **「设置 → 加入家庭网络（HC2:）」** 粘贴授权码（并可自由修改个人昵称与开启应用锁）即可通过 `tsnet` 专线直连聊天与多人视频；无法安装 APK 的 iPhone 设备则在 Safari 打开隧道网址，使用「授权手机号 + 16 位口令码」登录。
3. **后续补充隧道与域名（给 iPhone Safari 使用 + APK 断线兜底）**：
   - 等以后准备好域名和 Cloudflare Tunnel Token 后，管理员只需在 **「域名与兜底」** 填好并启动隧道；
   - 主节点会自动通过已经建立好的 `tsnet` 加密长连接，在后台把主域名与备用域名列表同步给所有在线成员加密持久化；离线成员下次经 `tsnet` 上线时也会自动收到最新域名列表。

---

## 常见问题排查

- **提示 `OAuth Scope` 或 `tag not allowed` 错误**：检查第 2 步创建 OAuth Client 时是否忘记勾选 `auth_keys` 写权限，或忘记给 OAuth Client 绑定 `tag:hearth-admin`，以及第 1 步 ACL 是否已保存 `tagOwners`。
- **成员端用 `HC2:` 授权码连不上管理端**：确认管理端已在「组网与设备」接入 `tsnet` 且节点带 `tag:hearth-admin`，同时确认管理端主机处于在线运行状态（通知栏显示“HearthChat 节点在线”）。
- **如何彻底踢出已入网设备**：在管理端 **「组网与设备」** 点击对应设备右侧的 **「踢出」**（调用 Tailscale `DELETE /api/v2/device/{id}`）；若已开启公网 Cloudflare 隧道给 iPhone 使用，请在成员管理中同时撤销对方账号授权。
