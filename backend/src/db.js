import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { DatabaseSync } from "node:sqlite";

const defaultDbPath = process.env.PREFIX?.includes("com.termux")
  ? path.join(os.homedir(), ".zeno-backend", "zeno.db")
  : "./data/zeno.db";

const dbPath = path.resolve(process.env.DB_PATH || defaultDbPath);
fs.mkdirSync(path.dirname(dbPath), { recursive: true });

export const db = new DatabaseSync(dbPath);
try { db.exec("PRAGMA journal_mode = WAL;"); } catch { db.exec("PRAGMA journal_mode = DELETE;"); }

db.exec(`
  PRAGMA foreign_keys = ON;
  CREATE TABLE IF NOT EXISTS admins (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    username TEXT UNIQUE NOT NULL,
    password_hash TEXT NOT NULL,
    salt TEXT NOT NULL,
    created_at INTEGER NOT NULL
  );
  CREATE TABLE IF NOT EXISTS users (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    username TEXT UNIQUE NOT NULL,
    sub_token TEXT UNIQUE NOT NULL,
    is_active INTEGER NOT NULL DEFAULT 1,
    expires_at INTEGER,
    data_limit_bytes INTEGER NOT NULL DEFAULT 0,
    used_bytes INTEGER NOT NULL DEFAULT 0,
    last_fetched_at INTEGER,
    created_at INTEGER NOT NULL
  );
  CREATE TABLE IF NOT EXISTS nodes (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    protocol TEXT NOT NULL,
    uri TEXT NOT NULL,
    is_enabled INTEGER NOT NULL DEFAULT 1,
    created_at INTEGER NOT NULL
  );
  CREATE TABLE IF NOT EXISTS announcements (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    title TEXT NOT NULL DEFAULT "",
    message TEXT NOT NULL DEFAULT "",
    updated_at INTEGER NOT NULL DEFAULT 0
  );
  INSERT OR IGNORE INTO announcements (id, title, message, updated_at) VALUES (1, "", "", 0);
`);
