# Infraharmonic Detector server

Self-hosted ingest and dashboard for session bundles. Nothing here calls an external analytics or cloud API. The dashboard draws a local x/y map from phone positions and does not fetch map tiles.

Do not expose port 8080 on the public internet. Put the service on a private network (WireGuard or Tailscale) or behind a TLS reverse proxy. The Compose file binds `127.0.0.1:8080` so a proxy or tunnel on the same host is required for remote phones.

## Deploy on m70

These steps are for the owner's Linux VM or LXC on Proxmox. This repository does not deploy them.

1. Copy this `server/` directory onto the VM.
2. Install Docker and the Compose plugin.
3. Edit `docker-compose.yml` and replace `IH_TOKEN` with a long random token.
4. From `server/`:

```bash
docker compose up -d --build
```

5. Put TLS in front, for example Caddy or nginx on the VM, proxying `https://infraharmonic.local` to `127.0.0.1:8080`. Or leave the port on localhost and reach it only through WireGuard/Tailscale.
6. On each phone: Preferences → Store and forward. Set Server URL to the HTTPS or tunnel URL, set Server token to `IH_TOKEN`, and turn on Send to server. Upload only on Wi-Fi is on by default.
7. Open the same Server URL in a browser to view the dashboard.

## Resource estimate

A small session (a few phones, a few minutes, CSV bundles) fits in about 512 MB RAM and 1 CPU. Longer Welch windows and several sessions at once are comfortable with 1–2 GB RAM and 2 CPUs. Disk is the bundle store: budget about 50–200 MB per phone-hour depending on enabled channels and sample rate. SQLite is enough for this workload. GPU is not used.

## API

- `POST /v1/bundles` start or resume an upload. Auth: `Authorization: Bearer <token>` or `X-Session-Key`.
- `PUT /v1/bundles/{id}?offset=N` append a chunk. A mismatched offset returns 409 and the current offset.
- `POST /v1/bundles/{id}/complete` checks SHA-256, decrypts AES-GCM bundles with the session key, and stores the zip. A repeated SHA-256 returns `duplicate`.
- `GET /api/sessions` and `GET /api/sessions/{id}` feed the dashboard.

Encrypted phone bundles are AES-GCM. The 12-byte nonce is prefixed to the ciphertext, matching the Android app.

## Processing

The server merges bundles in a session, runs longer Welch spectra, cross-device coherence, GCC-PHAT TDOA, and 2D multilateration with an uncertainty radius. Two phones stay low confidence. Harmonic peaks are tracked against the previous spectrum when one exists.

## RTK

`rnx2rtkp` from RTKLIB is detected if it is on `PATH`. It is not installed by this image. Until RINEX files and RTKLIB are provided, the hook returns a stub and phone baselines stay at the double-differenced pseudorange level.

## Tests

```bash
cd server
python3 -m venv .venv
. .venv/bin/activate
pip install -r requirements.txt
pytest -q
```
