# ZENO VPN REST API Documentation

Base URL: `http://127.0.0.1:3000/api` (Use HTTPS behind Nginx/Caddy/Cloudflare in production)

## Authentication
Protected endpoints require the header:
`Authorization: Bearer <JWT_TOKEN>`

### 1. Login
- **POST** `/api/auth/login`
- **Body:** `{ "username": "string", "password": "string" }`
- **Response:** `{ "success": true, "token": "<jwt>", "user": { ... } }`

### 2. Current User Profile
- **GET** `/api/auth/me` (Auth required)

### 3. Change Password
- **POST** `/api/auth/change-password` (Auth required)
- **Body:** `{ "currentPassword": "string", "newPassword": "string" }`

## Subscriptions

### 4. Get My Subscription
- **GET** `/api/subscription/me` (Auth required)
- **Response:** Returns plan name, status (`active` or `expired`), expiry date, days remaining, quota, personal `subscription_address`, and parsed server nodes.

### 5. Import Subscription URL or Raw Nodes
- **POST** `/api/subscription/import` (Auth required)
- **Body:** `{ "url": "https://..." }` OR `{ "payload": "vless://...\ntrojan://..." }`

### 6. Base64 Subscription Feed (External Client Compatible)
- **GET** `/api/subscription/feed/:token`
- **Response:** `text/plain` Base64-encoded node list with `Subscription-Userinfo` headers.

## Admin Endpoints (Admin Role Required)

### 7. Dashboard Metrics
- **GET** `/api/admin/stats`

### 8. List / Search Users
- **GET** `/api/admin/users?search=query`

### 9. Create User + Subscription
- **POST** `/api/admin/users`
- **Body:** `{ "username", "password", "email", "role", "plan_name", "expiry_days", "data_limit_gb", "raw_nodes" }`

### 10. Update User (Enable / Disable / Role / Password Reset)
- **PUT** `/api/admin/users/:id`

### 11. Delete User
- **DELETE** `/api/admin/users/:id`

### 12. Manage User Subscription
- **POST** `/api/admin/subscriptions/:userId`
- **Body:** `{ "plan_name", "status", "extend_days", "expires_at", "data_limit_gb", "regenerate_token", "raw_nodes" }`

### 13. Audit Logs
- **GET** `/api/admin/audit-logs`
