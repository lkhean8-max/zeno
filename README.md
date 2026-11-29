# ZENO VPN

A full-stack, mobile-built VPN client ecosystem engineered on Android using Termux, Kotlin, Jetpack Compose, Xray-core, hev-socks5-tunnel, Node.js, and SQLite.

## Repository Structure

- `android/`: Native Android VPN Client (`com.zeno.vpn`, Kotlin + Jetpack Compose + Xray-core ARM64 + JNI `hev-socks5-tunnel`)
- `backend/`: Subscription & Admin REST API (Node.js + Express + SQLite)
- `admin-panel/`: Mobile-friendly Dark Glassmorphism Web Admin Console served at `/admin`

## Key Features

- **Low-Latency Gaming & High-Throughput Engine:** Xray-core ARM64 + JNI `hev-socks5-tunnel` with XUDP multiplexing, `TCP_NODELAY`, anti-bufferbloat buffers, and live per-second `TProxyGetStats()` speed telemetry.
- **Multi-Protocol Support:** VLESS (XHTTP, Reality, WS, gRPC, TCP), VMess, Trojan, Shadowsocks, and WireGuard.
- **QR Code Export & In-App Scanner:** Generate QR codes for any node/subscription and scan QR codes offline via CameraX + ML Kit.
- **Rooted Hotspot VPN Share:** Forwards Wi-Fi hotspot & USB tethering through `tun0` via `su` policy routing and `iptables` NAT rules.
- **Live System Logs & Admin Broadcasts:** Real-time diagnostic console, `zeno://import` one-tap deep linking, and live admin notices from `/admin`.

## Quick Start

### 1. Build Android APK in Termux
```bash
cd /sdcard/zeno/android
gradle assembleDebug --no-daemon
cp -f app/build/outputs/apk/debug/app-debug.apk /sdcard/Download/ZENO-VPN-v1.0.0.apk
```

### 2. Start Backend & Admin Panel (`http://127.0.0.1:8080/admin`)
```bash
cd /sdcard/zeno/backend
npm install --no-bin-links
PORT=8080 \
JWT_SECRET="$(node -e "console.log(require('crypto').randomBytes(32).toString('hex'))")" \
ADMIN_USERNAME="admin" \
ADMIN_PASSWORD="ChangeThisStrongPassword!" \
npm start
```
