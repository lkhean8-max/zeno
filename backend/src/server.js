const path = require('path');
require('dotenv').config({ path: path.resolve(__dirname, '../.env') });

const express = require('express');
const cors = require('cors');
const helmet = require('helmet');
const { initDatabase } = require('./config/db');
const { apiLimiter } = require('./middleware/rateLimit');

const authRoutes = require('./routes/auth');
const subscriptionRoutes = require('./routes/subscription');
const adminRoutes = require('./routes/admin');

const app = express();
const PORT = parseInt(process.env.PORT || '3000', 10);

// Security & parsing middleware
app.use(
  helmet({
    contentSecurityPolicy: false // Allow inline WebUI scripts/styles for mobile APK & web console
  })
);
app.use(
  cors({
    origin: process.env.ALLOWED_ORIGINS === '*' ? '*' : process.env.ALLOWED_ORIGINS.split(',')
  })
);
app.use(express.json({ limit: '1mb' }));
app.use(express.urlencoded({ extended: true }));

// Apply rate limiting to API endpoints
app.use('/api', apiLimiter);

// Health check
app.get('/api/health', (req, res) => {
  res.json({
    success: true,
    service: 'ZENO VPN API',
    version: '1.0.0',
    timestamp: new Date().toISOString()
  });
});

// REST API routes
app.use('/api/auth', authRoutes);
app.use('/api/subscription', subscriptionRoutes);
app.use('/api/admin', adminRoutes);

// Serve Admin Panel & Client Web Application
const adminDir = path.resolve(__dirname, '../../admin');
const clientDir = path.resolve(__dirname, '../../client');

app.use('/admin', express.static(adminDir));
app.use('/', express.static(clientDir));

// Fallback for client routes
app.get('*', (req, res) => {
  if (req.path.startsWith('/api/')) {
    return res.status(404).json({ success: false, message: 'API endpoint not found.' });
  }
  res.sendFile(path.join(clientDir, 'index.html'));
});

// Initialize SQLite database then start server
initDatabase()
  .then(() => {
    app.listen(PORT, '0.0.0.0', () => {
      console.log('===============================================');
      console.log(` ZENO VPN Backend running on port ${PORT}`);
      console.log(` Client UI : http://localhost:${PORT}/`);
      console.log(` Admin UI  : http://localhost:${PORT}/admin/`);
      console.log(` API Health: http://localhost:${PORT}/api/health`);
      console.log('===============================================');
    });
  })
  .catch((err) => {
    console.error('Fatal database initialization error:', err);
    process.exit(1);
  });
