# ZENO VPN

Mobile-first Dark Liquid Glass VPN Control Plane, Subscription Management Engine, REST API, and Secure Admin Console.

## Architecture
- **Client App (`client/`)**: Dark Liquid Glass UI, connection status & telemetry, node selector, subscription expiry/status viewer, URL/Base64/URI subscription importer, one-tap subscription feed copy, and Android WebView `ZenoAndroidBridge`.
- **Admin Console (`admin/`)**: Role-based admin authentication, user creation/editing/disabling/deletion, remote subscription expiry & node updates, search, API health monitor, and security audit logs.
- **Backend (`backend/`)**: Node.js + Express + WebAssembly SQLite (`sql.js`), JWT authentication, `bcryptjs` password hashing, Helmet headers, and rate limiting.

## Quick Start
```bash
cd backend
cp .env.example .env
npm install --no-bin-links
npm start

