<p align="right"><sub>中文 | <a href="../platform-quickstart.md">English</a></sub></p>

# 管理平台快速上手

[返回首页](../../README.zh-CN.md) · [管理平台](platform.md) · [远程配置](remote-configuration.md)

从一台装有 Docker 的 Linux 主机，到第一台 SipLink 手机扫码绑定成功的最短步骤。证书、备份和全部配置项见[管理平台](platform.md)。

## 先决条件

- 一台装有 Docker 与 Compose 插件（`docker compose`）的 Linux 主机。主机上的 TCP 端口 `443`（HTTPS：网页控制台、绑定与同步）和 `389`（LDAP，托管通讯录用）不能被占用；手机要能访问到 `443`，使用托管通讯录时还要能访问到 `389`。
- 手机能访问到的域名或 IP 地址。只有 IP 地址也能绑定和同步；托管通讯录（默认要求 TLS）和通行密钥需要域名，见[托管通讯录与 LDAP 地址](platform.md#托管通讯录与-ldap-地址)和[两步验证](platform.md#两步验证)。

## 部署

改好前两行的两个值，然后整段运行：

```sh
PLATFORM_HOST={平台域名}
KEY_FILE={密钥文件路径}

mkdir -p siplink/data && cd siplink
curl -fLO https://raw.githubusercontent.com/tom231efa/siplink-android/dev/platform/compose.yaml
[ -e "$KEY_FILE" ] || head -c 64 /dev/urandom > "$KEY_FILE"
chmod 400 "$KEY_FILE"
sudo chown 10001:10001 data "$KEY_FILE"
printf 'SIPLINK_PUBLIC_URL=https://%s\nSIPLINK_KEY_PATH=%s\n' "$PLATFORM_HOST" "$KEY_FILE" > .env
docker compose up -d
```

- `{平台域名}`：手机能访问到的域名或 IP 地址。
- `{密钥文件路径}`：密钥文件的绝对路径，放在 `siplink` 目录之外，例如 `"$HOME/siplink-key"`。

这段命令新建目录 `siplink`，把 [`platform/compose.yaml`](../../platform/compose.yaml) 下载到其中，生成 64 字节的密钥文件（已有的不会被覆盖），把数据目录和密钥文件交给容器内的用户（uid `10001`），写好 `.env` 并启动平台。

**现在就备份密钥文件。** 数据库里的密码和内置 CA 的私钥都用它加密，数据库备份里不含它：没有密钥文件，备份无法使用。副本要与服务器和数据库备份分开存放。

## 创建第一个管理员并登录

```sh
docker compose exec -e LANG=zh_CN.UTF-8 siplink siplink admin create --super {用户名}
```

- `{用户名}`：2–32 个 ASCII 字母、数字或 `.`、`_`、`-`。

命令会打印一次性密码，只显示这一次。在浏览器打开 `https://{平台域名}`，接受证书警告：在把内置 CA 导入浏览器或上传自有证书之前，平台使用内置 CA，见[证书](platform.md#证书)。用一次性密码登录后会进入 **我的账号** 页，在那里设置新密码（至少 10 个字符，不能与用户名相同），点 **保存**。

## 创建第一个客户端

1. **区域**：**管理 → 区域** → **新建区域**，填写 **名称**，点 **创建**。
2. **配置模板**：**设备 → 配置模板** → **新建配置模板**，填写 **名称**，点 **创建**。在随后打开的 **账号** 页点 **添加账号**，填写 **账号名称** 和 PBX 的 **域名**（按需填写 **端口**、**传输方式**、**代理服务器**），点 **保存**。只想先试绑定、还没有 PBX 时，可以不加账号。
3. **客户端模板**：**设备 → 客户端模板** → **新建客户端模板**，填写 **名称**，选择第 2 步的 **配置模板**，点 **保存**。
4. **客户端**：**设备 → 客户端** → **新建客户端**，选择 **区域** 和 **客户端模板**，填写 **名称** 以及该账号的 **用户名** 和 **密码**，点 **保存**。

保存后进入该客户端的页面，二维码显示在 **绑定设备** 下。

## 手机扫码绑定

在手机上打开 SipLink → **设置 → 远程配置 → 扫描二维码**，扫码后点 **载入** 确认。二维码不在手边时，改点 **输入地址**，粘贴在客户端页面上用 **复制地址** 复制的地址，点 **下一步**，再点 **载入**。

手机凭二维码里的 `pin=` 信任平台，不需要导入证书。手机提示 **已载入远程配置** 后，刷新客户端页面，状态从 **待上线** 变为 **已绑定**。

## 下一步

- [证书](platform.md#证书)：把内置 CA 导入浏览器，或上传自有证书。
- [备份与恢复](platform.md#备份与恢复)：每日自动备份、加密下载、恢复。
- [配置项](platform.md#配置项)：环境变量、反向代理、二维码有效期。
- [通讯录](platform.md#通讯录)与[日常使用](platform.md#日常使用)：内部与外部通讯录、功能键模板、批量导入客户端。
- [两步验证](platform.md#两步验证)：管理员的身份验证器、通行密钥和邮箱验证码。
