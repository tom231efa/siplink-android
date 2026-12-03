<p align="right"><sub>中文 | <a href="../platform.md">English</a></sub></p>

# 管理平台

[返回首页](../../README.zh-CN.md) · [快速上手](platform-quickstart.md) · [功能特性](features.md) · [远程配置](remote-configuration.md)

SipLink 管理平台为 SipLink 安卓客户端集中下发配置：账号、通话设置、编解码器、CA 证书、通讯录和功能键。手机在 SipLink → 设置 → 远程配置 中扫描二维码完成绑定，之后定期同步。平台同时提供 LDAP 通讯录服务。

平台是一个 Go 程序，带网页控制台，数据保存在 SQLite 中，以 Docker 镜像发布。源码在本仓库的 [`platform/`](../../platform) 目录，设计见 [platform/docs/DESIGN.md](../../platform/docs/DESIGN.md)。

**先备份密钥文件。** 平台第一次启动时生成一个 64 字节的密钥文件（`SIPLINK_KEY_FILE`，Compose 部署时是卷 `key` 里的 `/key/siplink-key`）。数据库里的 SIP 密码、LDAP 密码、内置 CA 的私钥都用它加密。数据库备份**不含**密钥文件；没有密钥文件，备份无法使用。请把密钥文件复制（`docker compose cp siplink:/key/siplink-key {密钥备份路径}`）到与服务器、数据库备份都不同的地方，并且只让管理员能读到。

## 部署（Docker）

从空主机到第一台手机绑定成功的步骤见[快速上手](platform-quickstart.md)。

镜像：`ghcr.io/tom231efa/siplink`（linux/amd64、linux/arm64），标签为版本号和 `latest`。

1. 新建目录并下载 [`platform/compose.yaml`](../../platform/compose.yaml) 到其中，在旁边写好 `.env`，然后启动：

   ```sh
   cat > .env <<'EOF'
   SIPLINK_PUBLIC_URL=https://{平台域名}
   # 可选：主机上的端口，默认 443 和 389
   # SIPLINK_HTTPS_PORT={HTTPS 端口}
   # SIPLINK_LDAP_PORT={LDAP 端口}
   # 可选：固定镜像版本，默认 latest
   # SIPLINK_TAG={版本号}
   # 可选：手机访问 LDAP 用的名称，默认取 SIPLINK_PUBLIC_URL 的主机名
   # SIPLINK_LDAP_PUBLIC_HOST={平台域名}
   EOF

   docker compose up -d
   ```

   `{平台域名}` 换为手机能访问到的域名（或 IP 地址），固定版本时把 `{版本号}` 换为镜像标签。HTTPS 端口不是 443 时，地址里也要写上端口：`SIPLINK_PUBLIC_URL=https://{平台域名}:{HTTPS 端口}`。

   主机上不需要做任何准备。数据库及其备份在卷 `data` 里，密钥文件在卷 `key` 里；密钥文件由平台在第一次启动时生成。这份 `compose.yaml` 需要 0.2.1 或更新的镜像：更早的镜像无法写入密钥文件（日志里是 `create key file: … permission denied`）。

2. 备份密钥文件（见本文开头）：

   ```sh
   docker compose cp siplink:/key/siplink-key {密钥备份路径}
   ```

3. 创建第一个超级管理员（一次性密码只打印在终端，首次登录必须修改；`-e LANG=zh_CN.UTF-8` 使命令输出中文，见[语言](#语言)）：

   ```sh
   docker compose exec -e LANG=zh_CN.UTF-8 siplink siplink admin create --super {用户名}
   ```

平台没有初始化网页，在建好管理员之前网页上没有可被抢先占用的入口。

### 升级

```sh
docker compose pull
docker compose up -d
```

升级前先备份（见[备份与恢复](#备份与恢复)）。

**用 0.2.0 及更早版本的 `compose.yaml` 部署的平台**，数据在 `compose.yaml` 旁边的 `data/` 目录里，密钥文件在 `SIPLINK_KEY_PATH` 指向的位置。继续使用原来的 `compose.yaml` 即可，换成新镜像也照常工作。不要直接用现在的 `compose.yaml` 替换它：平台会带着空的卷和新生成的密钥文件启动。要把这样的部署迁到现在的 `compose.yaml`（镜像 0.2.1 或更新）：

```sh
docker compose down
# 此时把 compose.yaml 换成现在的版本；.env 里的 SIPLINK_KEY_PATH 不再使用。
docker compose run --rm --no-deps -u 0 -v "$PWD/data":/old-data:ro -v {密钥文件路径}:/old-key:ro --entrypoint sh siplink -c \
  'rm -f /data/siplink.db-wal /data/siplink.db-shm && cp -a /old-data/. /data/ && cp /old-key /key/siplink-key && chown -R 10001:10001 /data /key && chmod 600 /key/siplink-key'
docker compose up -d
```

`{密钥文件路径}` 是这个部署一直在用的密钥文件。迁移后原来的 `data/` 目录和密钥文件不再被读取；等平台运行正常、两者都有了新的备份之后再处理它们。

### 从源码构建镜像

```sh
docker build -t ghcr.io/tom231efa/siplink:dev platform
```

在仓库根目录运行；然后在 `.env` 中设置 `SIPLINK_TAG=dev`。

### 配置项

常用的环境变量（完整列表见 [platform/docs/DESIGN.md](../../platform/docs/DESIGN.md) §7.4）：

| 变量 | 默认值 | 作用 |
|---|---|---|
| `SIPLINK_PUBLIC_URL` | 必填 | 二维码和同步地址使用的公开地址 |
| `SIPLINK_HTTPS_PORT` / `SIPLINK_LDAP_PORT` | `443` / `389` | 主机上的端口。由 `compose.yaml` 读取，不是平台的变量；未设置 `SIPLINK_LDAP_PUBLIC_PORT` 时它跟随 `SIPLINK_LDAP_PORT` |
| `SIPLINK_TLS` | `auto` | `auto`：平台自己提供 HTTPS；`off`：由反向代理提供 HTTPS（见 `SIPLINK_TRUSTED_PROXIES`） |
| `SIPLINK_TLS_CERT_FILE` / `SIPLINK_TLS_KEY_FILE` | 空 | 使用自有证书文件（优先于在「系统」页面上传的证书和内置 CA） |
| `SIPLINK_TLS_EXTRA_NAMES` | 空 | 内置 CA 签发的服务器证书额外包含的名称（逗号分隔） |
| `SIPLINK_LDAP_PUBLIC_HOST` / `_PORT` | 公开地址的主机名 / `389` | 下发给手机的 LDAP 地址 |
| `SIPLINK_LDAP_REQUIRE_TLS` | `true` | LDAP 登录前必须先 StartTLS |
| `SIPLINK_ENROLL_DAYS` | `30` | 二维码的有效天数 |
| `SIPLINK_BACKUP_TIME` / `SIPLINK_BACKUP_KEEP` | `03:30` / `14` | 每日自动备份的时间和保留份数 |

## 证书

每个服务（HTTPS、LDAP）按顺序选用证书：环境变量指定的证书文件 → 在「系统」页面上传的自有证书（证书须包含该服务的名称：HTTPS 是 `SIPLINK_PUBLIC_URL` 的主机名，LDAP 是 `SIPLINK_LDAP_PUBLIC_HOST`）→ 内置 CA 签发的证书。没有服务使用内置 CA 的证书时，自动签发暂停；「系统」页面显示当前模式。

### 内置 CA 与浏览器

不配置证书时，平台用内置 CA 给自己签发 HTTPS 和 LDAP 证书。CA 在第一次启动时生成，有效期 20 年，以后不会重新生成（否则所有手机都要重新扫码）；服务器证书剩余不足 30 天或名称变化时自动续签。

- **手机**不需要导入 CA：二维码里带有 CA 公钥的指纹（`pin=`），手机第一次扫码时据此信任平台。
- **浏览器**在导入 CA 之前会提示连接不安全。CA 证书可以在「系统 → 证书 → 下载 CA 证书」下载，或用命令导出：

  ```sh
  docker compose exec siplink siplink pki export-ca /tmp/siplink-ca.pem
  docker compose cp siplink:/tmp/siplink-ca.pem .
  ```

  导入方法：
  - Windows（Edge、Chrome）：双击证书 → 安装证书 → 选择「受信任的根证书颁发机构」。
  - macOS：用「钥匙串访问」导入到「系统」钥匙串，打开证书，把「使用此证书时」设为「始终信任」。
  - Firefox：设置 → 隐私与安全 → 证书 → 查看证书 → 证书颁发机构 → 导入，勾选「信任由此证书颁发机构来标识网站」。
  - Debian / Ubuntu：复制到 `/usr/local/share/ca-certificates/siplink-ca.crt`，运行 `sudo update-ca-certificates`。

  导入前请核对「系统」页面上显示的 SHA-256 指纹。
- 「系统」页面的「重新签发服务器证书」只换服务器证书，CA 不变，手机无需重新扫码。命令行：`siplink pki show`、`siplink pki renew`。

### 使用自有证书

超级管理员在「系统 → 证书」切换到「自有证书」后，在「上传自有证书」上传证书链文件（PEM，服务器证书在前，中间证书随后；私有 CA 请把根证书附在最后）和**未加密**的私钥文件（PEM）。上传后立即生效，无需重启；私钥加密保存在数据库里（随备份一起），以后不能再查看或下载。命令行：

```sh
docker compose exec -T siplink sh -c 'cat > /tmp/chain.pem' < chain.pem
docker compose exec -T siplink sh -c 'umask 077; cat > /tmp/key.pem' < key.pem
docker compose exec -e LANG=zh_CN.UTF-8 siplink siplink pki import /tmp/chain.pem /tmp/key.pem
docker compose exec siplink rm /tmp/key.pem /tmp/chain.pem
```

（容器的根文件系统只读，`/tmp` 是内存盘，所以用标准输入写入文件。有提示时确认后在 `pki import` 后加 `--yes` 重新运行；运行中的平台在一分钟内启用。）

- **检查**：证书须能解析、私钥与服务器证书匹配、每个证书由下一个签发、当前有效、允许用于服务器身份验证、包含公开地址的主机名。不符合时页面说明原因，证书不会启用。
- **手机如何信任**：证书链被公共 CA 信任时，二维码不带 `pin`，手机按安卓系统的 CA 校验；链以私有根证书结尾时，二维码带这个根证书的 `pin`，配置文档也下发它，和内置 CA 一样。既不被公共 CA 信任、又不带根证书的链会被拒绝。
- **已绑定的手机**只信任第一次扫码时记住的 CA 和安卓系统的 CA。换成既不由它签发、也不被公共 CA 信任的证书（或从这样的证书回到内置 CA）后，这些手机无法同步，必须重新生成二维码并重新扫码；平台会先说明受影响的手机数量，确认后才生效。二维码中的 `pin` 改变时，已打印的二维码也需要重新打印。
- **LDAP**：证书不包含 LDAP 地址时，LDAP 继续使用内置 CA 的证书，自动签发不暂停。证书链中有「授权密钥标识符（AuthorityKeyIdentifier）为空」的证书时平台会提示：手机的 SIP/LDAP TLS 库（mbedTLS 3.6.0）会拒绝这样的证书。
- **到期提醒**：「到期前提醒天数」默认 30 天（1–365）。自有证书（含证书文件）进入提醒期后，「系统」页面和超级管理员的「概览」显示提醒，日志每天记一条警告；过期后显示「证书已过期，手机将无法同步」。`siplink health`（Docker 健康检查）在提醒期内仍为健康，**过期后为不健康**。内置 CA 的证书会自动续签，不提醒。
- **改用内置 CA**：「系统 → 证书 → 自有证书」中的「改用内置 CA」或 `siplink pki use-builtin` 回到内置 CA，自动签发立即恢复；需要重新扫码的手机数量会先显示，确认后才生效。
- 「证书」卡片顶部的「内置 CA / 自有证书」只切换显示内容，不改变正在使用的证书；正在使用的一方带有标记，页面默认打开正在使用的一方。

## 托管通讯录与 LDAP 地址

手机上的 LDAP 库只能按**域名**校验服务器证书，所以：

| `SIPLINK_LDAP_PUBLIC_HOST` | `SIPLINK_LDAP_REQUIRE_TLS` | 托管通讯录 |
|---|---|---|
| 域名 | 任意 | 以 StartTLS 下发 |
| IP 地址 | `true`（默认） | 不能加入配置模板；页面和启动日志会说明原因 |
| IP 地址 | `false` | 以不加密方式下发，配置模板页标明「不加密」 |

如果在要求 TLS 时把地址从域名改为 IP 地址，而配置模板中已有托管通讯录，这些通讯录也绝不会以不加密方式下发：相关客户端的配置不能通过校验、不再下发（客户端页面列出该通讯录），已绑定的手机继续使用上一次的有效配置，新手机无法绑定，直到从模板中移除该通讯录，或改为上表中的其他情形。

要加密的托管通讯录，请给平台一个 DNS 名称并设置 `SIPLINK_LDAP_PUBLIC_HOST`。外部 LDAP 目录不受此限制，但同样遵守手机的规则：StartTLS 需要域名。

## 通讯录

「通讯录」页面在一个列表中管理两种通讯录，可按名称、标识或服务器地址搜索，按类型筛选：

- **内部**：平台托管的通讯录，由平台的 LDAP 服务提供，在页面上维护联系人、导入导出。
- **外部**：其他 LDAP 服务器的连接信息：服务器、端口、加密方式、登录名（Bind DN）、密码方式、搜索基准、最大结果数、属性和过滤器。

类型在「新建通讯录」时选择，创建后不可修改。外部通讯录的密码方式：

- **匿名**：不登录；不保存登录名（Bind DN），选择此方式时隐藏该字段。
- **统一设置**：密码保存在平台（加密），所有客户端相同；保存后不再显示，留空表示不修改。
- **按客户端设置**：在客户端页面或客户端 CSV 导入中逐个填写。

配置模板的「通讯录」中通过「添加通讯录」选择全局或本区域的通讯录，并设置在手机上显示的名称（留空为通讯录名称）、线路、来电/去电查询和启用；内部通讯录另有最大结果数和凭据（自动或 LDAP 账号）。选定后不可更换为其他通讯录，需更换时移除后重新添加。修改外部通讯录后，使用它的配置模板在客户端下次同步时生效。被配置模板使用的通讯录不能删除，页面列出使用它的模板。

升级说明：旧版本中直接填写在配置模板里的外部 LDAP，升级后自动转为外部通讯录（同一区域内连接信息和密码完全相同的合并为一个；重名时自动加「（2）」等后缀），手机收到的配置不变。模板中保存过外部 LDAP 密码时，升级须使用原密钥文件，否则数据库不会升级，平台无法启动。旧版本中保存了登录名的匿名外部通讯录，升级时清除登录名（手机曾用该登录名、不带密码登录），客户端在下次同步时生效。

## 分组与标签

「设备 → 分组与标签」页面管理客户端的分组和标签，仅用于在控制台中整理客户端，不影响下发给手机的配置。

- **分组**：属于一个区域；每个客户端最多属于一个本区域的分组。名称在区域内唯一（不区分大小写），每个区域最多 100 个。区域管理员只能看到和管理自己区域的分组。客户端改到其他区域时离开原分组。删除分组后，其中的客户端变为无分组。
- **标签**：所有区域共用一个列表，名称唯一（不区分大小写，不能包含分号），颜色从固定的几种中选择；最多 500 个，每个客户端最多 10 个。所有管理员都可以新建标签，并给自己可编辑的客户端添加或移除标签；标签已用于其他区域的客户端时，区域管理员不能修改或删除它。
- **客户端列表**：按分组（含「无分组」）和标签筛选，选择多个标签时显示同时带有这些标签的客户端；筛选条件保存在网址中。勾选客户端后可批量设置分组、添加标签或移除标签；所选客户端或分组中有不可操作的项时，整个操作被拒绝，不做任何修改。
- **CSV 导入**：可选列「分组」「标签」（英文 `group`、`tags`）。分组须为该行区域中已有的分组；多个标签以 `;` 或 `；` 分隔，不存在的标签在确认导入时自动创建（灰色）。不含这两列的旧文件照常导入。
- **审计日志**：记录分组和标签的新建、修改、删除，以及每个客户端分组或标签的变化（批量操作时每个客户端一条）。

## 两步验证

管理员在「我的账号」中自行启用两步验证，输入密码之后再验证一次。可用方式：

- **身份验证器**（TOTP，30 秒、6 位，如 Google Authenticator、Microsoft Authenticator）：扫描二维码或输入密钥，输入一次验证码后启用。
- **通行密钥**（WebAuthn）：可添加多个。需要安全的访问地址：`SIPLINK_PUBLIC_URL` 为 `https://` 加域名，或 `http://localhost`；地址为 IP 或其他 `http://` 地址时不提供。浏览器须通过 `SIPLINK_PUBLIC_URL` 原样访问平台，并信任平台证书（使用内置 CA 时先导入 CA，见上文）。
- **邮箱验证码**：须先在「我的账号」填写并验证邮箱，且已配置邮件服务。验证码 10 分钟内有效，每个最多输错 5 次；每分钟最多发送 1 次，每小时最多 5 次。

启用第一种方式时生成 10 个**恢复码**，在 5 分钟内或点击「完成」之前可以查看，之后不再显示；每个只能用一次，可代替任一方式。启用第一种方式时，该管理员的其他会话全部结束。关闭方式、删除最后一个通行密钥、重新生成恢复码和修改邮箱都须再次输入密码。连续 5 次验证失败（含再次输入密码和查看客户端密码时输错）后，该管理员 15 分钟内不能再验证。

首次登录的顺序：密码 → 两步验证（已启用时）→ 修改一次性密码 → 启用两步验证（要求启用时）。

**要求区域管理员启用**：超级管理员在「系统 → 两步验证」打开「区域管理员必须启用两步验证」。之后未启用的区域管理员登录后只能进入「我的账号」，启用一种方式后才能使用其他页面，且不能关闭最后一种方式。超级管理员不受此限制。

**超级管理员**：超级管理员的邮箱只能由本人在「我的账号」中修改；已启用两步验证的超级管理员不能被修改角色。另一位超级管理员仍可以「重置密码」或停用其账号，但已启用两步验证时，仅凭新密码无法登录。

**唯一方式不可用时**（例如访问地址改为 IP 后通行密钥不再可用，或邮件服务未配置），登录仍要求两步验证，须使用恢复码或下文的重置。

**无法登录时**：

- 区域管理员：超级管理员在「管理员 → 编辑」中「重置两步验证」。
- 任何管理员（包括超级管理员）：在服务器上运行

  ```sh
  docker compose exec siplink siplink admin reset-2fa {用户名}
  ```

  `{用户名}` 替换为该管理员的用户名。全部验证方式和恢复码被删除，该管理员的会话全部结束；邮箱保留，但须重新验证。

## 管理员密码

「系统 → 安全 → 密码强度检测」（超级管理员可修改，默认开启）开启时，管理员在「我的账号」设置的新密码须为 10–256 个字符且不得与用户名相同；关闭后只要求不为空且不超过 256 个字符。平台生成的一次性密码不受影响。该开关同样决定下载加密备份时加密口令的最短长度。

## 邮件

超级管理员在「邮件」页面配置 SMTP：服务器、端口、加密方式（STARTTLS / TLS / 不加密）、用户名、密码、发件地址和发件人名称。密码加密保存，保存后不再显示；留空表示不修改，清空用户名时一并删除密码；修改服务器、端口或加密方式时须重新输入密码（未设置用户名时除外）。「发送测试邮件」失败时显示服务器的回复；其他页面发送失败时只显示「邮件发送失败。」，原因记录在日志中。

- 服务器证书按系统根证书校验，主机名须与证书一致；STARTTLS 方式下服务器必须支持 STARTTLS。
- 「不加密」时不能使用用户名和密码登录（发往本机 `localhost` 除外）。
- 邮件目前只用于两步验证的验证码。

## 备份与恢复

- 每天 `SIPLINK_BACKUP_TIME`（容器时区）自动备份到 `/data/backups/siplink-{日期}.db`（在卷 `data` 里），保留 `SIPLINK_BACKUP_KEEP` 份。「系统」页面可以「立即备份」。
- 命令行：`docker compose exec siplink siplink backup /data/backups/{文件名}.db`。把备份从卷里复制出来：`docker compose cp siplink:/data/backups/{文件名}.db .`
- 备份先以临时文件名（`.partial-…`）写在目标旁边，写完才改为正式文件名。失败或被中断（包括在命令行按 Ctrl+C）的备份不留下文件；容器停止时留在 `/data/backups` 里的临时文件在下次启动时删除。
- 恢复：停止平台，把备份文件放到 `/data/siplink.db` 的位置（删除旧的 `siplink.db-wal`、`siplink.db-shm`），用**同一个密钥文件**启动，命令见[下文](#下载备份)。没有原密钥文件时，加密的密码不可用，两步验证的恢复码和邮箱验证码也无法验证（需 `reset-2fa`）。
- 密钥文件不在备份里，见本文第一段。

### 下载备份

超级管理员在「系统 → 备份」列表中点击某个备份的「下载」，在弹出的对话框中输入当前密码后下载。

- **加密**（默认开启）：输入两次加密口令（「密码强度检测」开启时至少 10 个字符，最多 256 个字符），下载 `{备份文件名}.db.age`，格式为 [age](https://github.com/FiloSottile/age)（口令加密）。平台不保存口令，忘记口令后文件无法打开。
- **不加密**：下载与服务器上相同的 `{备份文件名}.db`。文件含全部配置、管理员密码哈希和加密保存的密码，请妥善保管。
- 下载的文件只有数据库备份，不含密钥文件；恢复时仍须使用原密钥文件。每次下载记入审计日志（文件名、是否加密），口令不记录。

打开加密的备份（需要 age 1.0 以上版本，Debian / Ubuntu 可 `sudo apt install age`，其他系统见 age 的 Releases 页面）：

```sh
age -d -o {备份文件名}.db {备份文件名}.db.age
```

`{备份文件名}` 替换为下载的文件名（不含扩展名），命令会提示输入加密口令。没有 age 时，也可以用官方 Go 镜像运行同一程序：

```sh
docker run --rm -it -v "$PWD":/w -w /w golang:1.27.4-trixie go run filippo.io/age/cmd/age@v1.3.2 -d -o {备份文件名}.db {备份文件名}.db.age
```

从备份恢复，在放有 `compose.yaml` 和备份文件的目录里运行：

```sh
docker compose stop siplink
docker compose run --rm --no-deps -u 0 -v "$PWD":/in:ro --entrypoint sh siplink -c \
  'cp /in/{备份文件名}.db /data/siplink.db && rm -f /data/siplink.db-wal /data/siplink.db-shm && chown 10001:10001 /data/siplink.db && chmod 600 /data/siplink.db'
docker compose start siplink
```

密钥文件必须是生成该备份的平台所用的那一个。换到新主机时，在第一次启动之前把两者都放好，当前目录里要有 `compose.yaml`、`.env`、密钥文件的副本和备份文件：

```sh
docker compose run --rm --no-deps -u 0 -v "$PWD":/in:ro --entrypoint sh siplink -c \
  'cp /in/{密钥备份文件名} /key/siplink-key && cp /in/{备份文件名}.db /data/siplink.db && chown 10001:10001 /key/siplink-key /data/siplink.db && chmod 600 /key/siplink-key /data/siplink.db'
docker compose up -d
```

`{密钥备份文件名}` 是密钥文件副本的文件名。

## 日常使用

- 顺序：区域 → 通讯录（可选，内部或外部）→ 配置模板（账号、设置、选用通讯录）→ 功能键模板（可选）→ 客户端模板 → 客户端 → 打印或展示二维码。
- 客户端可以批量导入：「客户端 → 批量导入」可下载每个客户端模板的 CSV 表头，先检查再确认。每个文件（或粘贴的文本）最多 2000 个客户端、4 MB；超过的整份拒绝。
- 名称排序按 Unicode 码位，**不是按拼音**；同音或常用字的先后可能与习惯不同。
- 客户端页面显示手机上报的 SipLink 版本、版本号和 User-Agent。平台向所有版本下发同一份配置，旧版本会忽略不认识的字段。
- 管理员查看客户端保存的密码前须再次输入自己的密码，每次查看都记入审计日志。
- 配置模板的「高级设置」中可设置会议室人数上限（2–30，默认 30）、自动适应网络（默认开启）和 STUN 服务器（主机名或 IP 地址，可带端口；留空表示不使用）。保持默认值的模板，下发给手机的配置与之前完全相同；旧版本应用会忽略这些设置。
- 配置模板的账号可设置「快速超时（毫秒）」：留空为关闭（默认），否则为 200–10000 毫秒。账号设有备用服务器时，服务器在这段时间内没有响应即视为不可达，账号立即改用另一台服务器；没有备用服务器时该值照常保存和下发，但不起作用。未设置快速超时的账号，下发给手机的配置与之前完全相同。

## 语言

网页控制台和命令行有八种语言，各以本语言的名称列出：中文（简体）、English、日本語、العربية（从右向左显示）、Français、中文（繁體）、Русский、Español。

- **切换**：用户菜单「外观」下的「语言」；登录页和两步验证页底部的下拉框。
- **选用顺序**：管理员保存的语言 → 浏览器之前的选择（Cookie）→ 浏览器的语言（`Accept-Language`）→ 都不匹配时为 English。在菜单中的选择保存到该管理员名下，换浏览器后仍然有效；登录前选择的语言，在登录时成为该管理员的语言（该管理员尚未保存语言时）。
- **邮件**：验证码邮件使用收件管理员的语言；测试邮件使用发送者的语言。
- **客户端 CSV 导入**：仍接受中文列名，也可改用英文列名 `name`、`region`、`client_template`、`note`、`group`、`tags`、`{profile} username`、`{profile} password`、`{profile} auth user`、`{profile} display name`、`{directory} LDAP password`（`{profile}`、`{directory}` 为配置模板中的账号和通讯录；英文列名不区分大小写）。一个文件只用一种语言：表头含「名称」列时按中文列名读取，其中的英文列名视为多余的列而忽略；否则按英文列名读取。某一列同时对应两个字段（例如账号「X LDAP」与通讯录「X」都会生成 `X LDAP password`），或同一字段出现两列时，整个文件会被拒绝并指出该列；这样的客户端模板也无法下载表头，需先重命名账号或通讯录。控制台为简体或繁体中文时，下载的模板为中文列名，其他语言时为英文列名；内部通讯录导出的 CSV 同样如此。
- **命令行**（容器内的 `siplink`）：默认英文；语言依次取 `LC_ALL`、`LC_MESSAGES`、`LANG`。中文输出：

  ```sh
  docker compose exec -e LANG=zh_CN.UTF-8 siplink siplink admin create --super {用户名}
  ```

- **审计日志**：本版本之前写入的条目保留原来的中文；新条目按查看者的语言显示。
- **从右向左的页面**（العربية）：客户端、分组、标签、模板等名称按名称本身的方向显示，中文或拉丁字母的名称从左向右排列，过长时在名称末尾淡出。
- 下发给手机的配置文档和 SipLink 应用不受控制台语言影响。
