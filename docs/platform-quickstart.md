<p align="right"><sub><a href="zh-CN/platform-quickstart.md">中文</a> | English</sub></p>

# Management platform quickstart

[Home](../README.md) · [Management platform](platform.md) · [Remote configuration](remote-configuration.md)

The shortest path from a Linux host with Docker to the first SipLink phone bound by QR code. Certificates, backups and all options are in [Management platform](platform.md).

## Prerequisites

- A Linux host with Docker and the Compose plugin (`docker compose`). TCP ports `443` (HTTPS: web console, binding and sync) and `389` (LDAP, for hosted directories) must be free on the host; the phones must reach `443`, and `389` when hosted directories are used.
- A domain name or an IP address the phones can reach. An IP address is enough for binding and sync; hosted directories (with TLS required, the default) and passkeys need a domain name, see [Hosted directories and the LDAP address](platform.md#hosted-directories-and-the-ldap-address) and [Two-step verification](platform.md#two-step-verification).

## Deploy

Set the two values in the first lines, then run the block:

```sh
PLATFORM_HOST={platform-domain}
KEY_FILE={key-file-path}

mkdir -p siplink/data && cd siplink
curl -fLO https://raw.githubusercontent.com/tom231efa/siplink-android/dev/platform/compose.yaml
[ -e "$KEY_FILE" ] || head -c 64 /dev/urandom > "$KEY_FILE"
chmod 400 "$KEY_FILE"
sudo chown 10001:10001 data "$KEY_FILE"
printf 'SIPLINK_PUBLIC_URL=https://%s\nSIPLINK_KEY_PATH=%s\n' "$PLATFORM_HOST" "$KEY_FILE" > .env
docker compose up -d
```

- `{platform-domain}`: the domain name or IP address the phones can reach.
- `{key-file-path}`: an absolute path for the key file, outside the `siplink` directory, for example `"$HOME/siplink-key"`.

The block makes the directory `siplink`, downloads [`platform/compose.yaml`](../platform/compose.yaml) into it, makes the 64-byte key file (an existing one is kept), gives the data directory and the key file to the container's user (uid `10001`), writes `.env` and starts the platform.

**Back up the key file now.** The passwords and the private key of the built-in CA in the database are encrypted with it, and database backups do not contain it: without the key file a backup cannot be used. Keep the copy apart from both the server and the database backups.

## Create the first administrator and sign in

```sh
docker compose exec siplink siplink admin create --super {user-name}
```

- `{user-name}`: 2–32 ASCII letters, digits, `.`, `_` or `-`.

The command prints a one-time password, shown only this once. Open `https://{platform-domain}` in a browser and accept the certificate warning: the platform uses its built-in CA until that CA is imported into the browser or an own certificate is uploaded, see [Certificates](platform.md#certificates). Sign in with the one-time password; the **My account** page opens. Set a new password there (at least 10 characters, different from the user name) and click **Save**.

## Create the first client

1. **Region**: **Administration → Regions** → **New region**, enter a **Name**, click **Create**.
2. **Configuration template**: **Devices → Configuration templates** → **New configuration template**, enter a **Name**, click **Create**. On the **Accounts** tab that opens, click **Add account**, enter an **Account name** and the **Domain** of the PBX (**Port**, **Transport** and **Proxy server** as needed), click **Save**. To try binding without a PBX, skip the account.
3. **Client template**: **Devices → Client templates** → **New client template**, enter a **Name**, choose the **Configuration template** of step 2, click **Save**.
4. **Client**: **Devices → Clients** → **New client**, choose the **Region** and the **Client template**, enter a **Name** and the account's **User name** and **Password**, click **Save**.

The client page opens and shows the QR code under **Bind device**.

## Bind the phone

On the phone, open SipLink → **Settings → Remote configuration → Scan QR code**, scan the code and confirm with **Load**. Without the code in front of the camera, tap **Enter address** instead, paste the address copied with **Copy URL** on the client page and tap **Next**, then **Load**.

The phone trusts the platform by the `pin=` in the code; no certificate has to be imported. When **Remote configuration loaded** appears, the client page shows **Bound** instead of **Pending** after a refresh.

## Next steps

- [Certificates](platform.md#certificates): import the built-in CA into browsers or upload an own certificate.
- [Backup and restore](platform.md#backup-and-restore): daily automatic backups, encrypted downloads, restoring.
- [Configuration options](platform.md#configuration-options): environment variables, reverse proxy, how long a QR code stays valid.
- [Directories](platform.md#directories) and [Daily use](platform.md#daily-use): internal and external directories, key templates, bulk import of clients.
- [Two-step verification](platform.md#two-step-verification): authenticator app, passkeys and e-mail codes for administrators.
