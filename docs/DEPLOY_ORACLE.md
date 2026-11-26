# Going live on Oracle Cloud Always Free

One free ARM server runs everything with Docker Compose:

```
https://<you>.duckdns.org
        │
   ┌────▼─────┐  Let's Encrypt HTTPS, gzip, caching
   │  Caddy   │── /             → Angular app (built into the image)
   │  (web)   │── /api/*        → backend:8080
   └────┬─────┘── /actuator/health → backend:8080 (UP/DOWN only)
   ┌────▼─────┐
   │ Spring   │  prod profile; Flyway migrates on start; the scheduled jobs run here (one instance)
   └────┬─────┘
   ┌────▼─────┐
   │ Postgres │  Docker volume; nightly pg_dump (photos are in the DB, so this covers everything)
   └──────────┘
```

Files: `deploy/` in this repo (compose, `.env.example`, scripts), and `Dockerfile` + `deploy/Caddyfile` in
the web repo. On the server the two repos sit side by side in `~/sahvasa/backend` and `~/sahvasa/web`.

Cost: ₹0 within the Always Free limits (up to 4 ARM cores, 24 GB RAM, 200 GB disk, 10 TB traffic a month).
Check Oracle's current Always Free terms when you sign up; they can change.

---

## 1. Oracle account

1. Sign up at <https://www.oracle.com/cloud/free/>. A card is needed for identity checks; Always Free
   resources are not charged.
2. **Home region: India West (Mumbai) or India South (Hyderabad).** It cannot be changed later, and
   Always Free compute only runs in the home region.
3. **Recommended: upgrade to Pay As You Go** (Billing → Upgrade). Always Free resources stay free, but
   Oracle stops reclaiming "idle" free servers, which a small app easily looks like (under 20% CPU,
   network and memory for 7 days). Then set a budget alert of ₹100 (Billing → Budgets) so any mistake
   that would cost money emails you.

## 2. Create the server

Compute → Instances → **Create instance**:

| Field | Value |
|---|---|
| Image | Canonical **Ubuntu 24.04** |
| Shape | Ampere **VM.Standard.A1.Flex**, **2 OCPU, 12 GB** (leaves free room for a second server later) |
| Networking | Create a new VCN with a **public subnet**, **assign a public IPv4 address** |
| SSH keys | Upload your public key (`ssh-keygen -t ed25519` on your PC if you have none; upload `~/.ssh/id_ed25519.pub`) |
| Boot volume | Default (~47 GB) is fine; up to 200 GB is free |

"Out of capacity" is common for free ARM servers: try another availability domain, try again later,
or start with 1 OCPU / 6 GB and resize afterwards.

Note the **public IP** once it is running.

## 3. Open ports 80 and 443

Networking → Virtual cloud networks → your VCN → the public subnet → **Default Security List** →
**Add Ingress Rules**, source `0.0.0.0/0`:

- TCP, destination port **80**
- TCP, destination port **443**
- UDP, destination port **443** (HTTP/3, optional)

(The server has its own firewall too; the setup script opens the same ports there.)

## 4. Free domain (DuckDNS)

1. Log in at <https://www.duckdns.org>, add a subdomain, e.g. `sahvasa` → `sahvasa.duckdns.org`.
2. Set its IP to the server's public IP. The IP stays the same as long as the instance exists.
3. Check from your PC: `nslookup sahvasa.duckdns.org` should print that IP.

A real domain later? Point an A record at the same IP, change `DOMAIN` in `.env`, run `./deploy.sh`.
Invitation links already sent keep pointing at the old address.

## 5. Set up the server

```bash
ssh ubuntu@<public-ip>
curl -fsSL https://raw.githubusercontent.com/VikramRathodk/Society-Management-System/master/deploy/setup-server.sh -o setup-server.sh
bash setup-server.sh
exit            # log in again so the docker group applies
```

It installs updates, Docker and automatic security updates, opens the firewall and clones both repos
into `~/sahvasa`. If the repos are private, the clone asks for a GitHub user and a personal access token
(read-only, *Contents* permission on these two repos); add `git config --global credential.helper store`
first so later deploys don't ask again.

## 6. Copy the files that are not in git

From PowerShell on your PC:

```powershell
scp "D:\angular_projects\Society-Management-System-Backend\secrets\firebase-service-account.json" ubuntu@<public-ip>:~/sahvasa/backend/secrets/
scp "D:\angular_projects\Society Management - Web\src\environments\firebase.ts" ubuntu@<public-ip>:~/sahvasa/web/src/environments/
```

## 7. Configure

```bash
cd ~/sahvasa/backend/deploy
cp .env.example .env && chmod 600 .env
openssl rand -base64 48               # → JWT_SECRET
openssl rand -base64 24 | tr -d '/+=' # → POSTGRES_PASSWORD
nano .env
```

Fill at least `DOMAIN`, `POSTGRES_PASSWORD`, `JWT_SECRET`, `BOOTSTRAP_ADMIN_PHONE`,
`BOOTSTRAP_ADMIN_PASSWORD` (8–72 characters). Leave billing off and Razorpay in test mode for now.

## 8. First start

```bash
cd ~/sahvasa/backend/deploy
./deploy.sh
```

The first build takes 5–10 minutes (Gradle and npm downloads); later deploys are faster. When it prints
`Backend is UP.`, open `https://<DOMAIN>`. Caddy may need a minute for the certificate on first visit.

Then:

1. Log in with the bootstrap phone/password and **change the password** (Profile).
2. Remove `BOOTSTRAP_ADMIN_PHONE` and `BOOTSTRAP_ADMIN_PASSWORD` from `.env`, then `docker compose up -d`.
3. Create the first society, its structure and its admin.

## 9. Smoke test

- Login, dashboard, stats
- An invitation link and its QR code open `https://<DOMAIN>/invite/...`
- Gate: log a visitor **with a photo** (checks the 6 MB upload limit)
- Allow notifications in the browser, then trigger a visitor/notice: a push arrives
- Razorpay (test mode) payment, if you use online payments
- Phone: the landing page and the app on mobile data

## 10. Backups

```bash
chmod +x ~/sahvasa/backend/deploy/*.sh
~/sahvasa/backend/deploy/backup.sh           # try once
crontab -e
# add:
30 2 * * * $HOME/sahvasa/backend/deploy/backup.sh >> $HOME/backups/backup.log 2>&1
```

Backups in `~/backups` die with the server, so copy them off it: either download now and then
(`scp ubuntu@<ip>:~/backups/*.dump .`) or set up `rclone` to Oracle Object Storage (20 GB free,
S3-compatible) and put `RCLONE_REMOTE=oos:sahvasa-backups` before the command in the cron line.

**Test a restore once** into a scratch database before you rely on it:

```bash
cd ~/sahvasa/backend/deploy
docker compose exec -T db createdb -U sahvasa restore_test
docker compose exec -T db pg_restore -U sahvasa -d restore_test < ~/backups/<file>.dump
docker compose exec -T db dropdb -U sahvasa restore_test
```

## 11. Automatic deploys from GitHub

Every push to `master` in either repo runs `deploy.sh` on the server.

1. On your PC: `ssh-keygen -t ed25519 -f sahvasa_deploy -N '""'` (PowerShell) — makes `sahvasa_deploy`
   and `sahvasa_deploy.pub`.
2. Add the public key on the server: append the content of `sahvasa_deploy.pub` to `~/.ssh/authorized_keys`.
3. In **both** GitHub repos → Settings → Secrets and variables → Actions:
   - Secret `DEPLOY_SSH_KEY` = the full content of `sahvasa_deploy` (private key)
   - Variable `DEPLOY_HOST` = the public IP
   - Variable `DEPLOY_USER` = `ubuntu`
4. Actions tab → *Deploy* → *Run workflow* to try it. Delete the key files from your PC afterwards, or
   keep them somewhere safe.

The workflow is skipped while `DEPLOY_HOST` is unset, so merging before the server exists is harmless.
It does not run tests; run them locally before merging.

## 12. Hardening and services

- **Firebase web key:** Google Cloud Console → APIs & Services → Credentials → *Browser key* →
  HTTP referrers: `https://<DOMAIN>/*` (and `http://localhost:4200/*` for dev).
- **Uptime alerts:** a free UptimeRobot monitor on `https://<DOMAIN>/actuator/health` (keyword `UP`).
- **Email** (invitations, notices by mail): Brevo free plan (300/day). `MAIL_PROVIDER=smtp`,
  `SMTP_HOST=smtp-relay.brevo.com`, the SMTP login it gives you, and `MAIL_FROM` on a domain you
  verified with Brevo. DuckDNS can't carry email records, so this needs a real domain.
- **Razorpay live:** after KYC, live keys + `RAZORPAY_MODE=live`, and the webhook
  `https://<DOMAIN>/api/webhooks/razorpay` with its secret in `RAZORPAY_WEBHOOK_SECRET`.
- **SSH:** keys only is Oracle's default. Optionally `sudo apt install fail2ban`.

## Everyday commands

```bash
cd ~/sahvasa/backend/deploy
docker compose ps                         # what is running
docker compose logs -f --tail 100 backend # backend logs
docker compose restart backend            # after editing .env:  docker compose up -d
./deploy.sh                               # pull master of both repos, rebuild, restart
docker compose exec db psql -U sahvasa society_management_db
```

**Roll back:** `git -C ~/sahvasa/backend reset --hard <good-commit>` (or the web repo), then
`docker compose up -d --build`. Do not roll back across a Flyway migration without restoring the
matching backup: old code fails validation against a newer schema.

Each deploy restarts the backend: 20–40 seconds of "can't reach server". Deploy outside society
rush hours (mornings and evenings at the gate).
