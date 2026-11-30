#!/usr/bin/env node
"use strict";

// Place this file at netlify-auth-site/private-cloud/migrate.js.
// Uses the existing "pg" production dependency and SQL files in ./migrations.
const fs = require("node:fs/promises");
const path = require("node:path");
const crypto = require("node:crypto");
const { Client } = require("pg");

const connectionString = process.env.ARVIO_DATABASE_URL || process.env.DATABASE_URL;
const migrationsDir = path.join(__dirname, "migrations");
const waitMs = 60_000;
const retryable = new Set([
  "ECONNREFUSED", "ETIMEDOUT", "ENOTFOUND", "EHOSTUNREACH", "ECONNRESET", "57P03", "53300"
]);

function sleep(ms) {
  return new Promise(resolve => setTimeout(resolve, ms));
}

async function connectToDatabase() {
  if (!connectionString) throw new Error("DATABASE_URL or ARVIO_DATABASE_URL is required");
  const start = Date.now();
  while (true) {
    const client = new Client({ connectionString, connectionTimeoutMillis: 5_000, application_name: "arvio-migrator" });
    try {
      await client.connect();
      return client;
    } catch (error) {
      await client.end().catch(() => {});
      if (!retryable.has(error.code) || Date.now() - start >= waitMs) throw error;
      console.warn(`[migrate] PostgreSQL not ready (${error.code}); retrying`);
      await sleep(2_000);
    }
  }
}

async function run() {
  const names = (await fs.readdir(migrationsDir))
    .filter(name => name.endsWith(".sql"))
    .sort();
  if (names.length === 0) throw new Error(`No .sql migrations found in ${migrationsDir}`);

  // An earlier ARVIO patch used 004 for both OIDC and device inventory.
  // Normalize such prefixes before introducing a migration-history ledger.
  const prefixes = new Map();
  for (const name of names) {
    const match = /^(\d+)_/.exec(name);
    if (!match) throw new Error(`Migration must begin with a numeric prefix: ${name}`);
    if (prefixes.has(match[1])) {
      throw new Error(`Duplicate migration number ${match[1]}: ${prefixes.get(match[1])} and ${name}`);
    }
    prefixes.set(match[1], name);
  }

  const db = await connectToDatabase();
  let locked = false;
  try {
    // The session lock prevents two ARVIO API instances racing migrations.
    await db.query("SELECT pg_advisory_lock(79622026::bigint)");
    locked = true;
    await db.query(`
      CREATE TABLE IF NOT EXISTS public.arvio_schema_migrations (
        filename text PRIMARY KEY,
        sha256 char(64) NOT NULL,
        applied_at timestamptz NOT NULL DEFAULT now()
      )
    `);

    for (const filename of names) {
      const sql = await fs.readFile(path.join(migrationsDir, filename), "utf8");
      const sha256 = crypto.createHash("sha256").update(sql).digest("hex");
      await db.query("BEGIN");
      try {
        const existing = await db.query(
          "SELECT sha256 FROM public.arvio_schema_migrations WHERE filename = $1",
          [filename]
        );
        if (existing.rowCount > 0) {
          if (existing.rows[0].sha256.trim() !== sha256) {
            throw new Error(`Migration was modified after application: ${filename}`);
          }
          console.log(`[migrate] already applied: ${filename}`);
        } else {
          console.log(`[migrate] applying: ${filename}`);
          await db.query(sql);
          await db.query(
            "INSERT INTO public.arvio_schema_migrations (filename, sha256) VALUES ($1, $2)",
            [filename, sha256]
          );
          console.log(`[migrate] applied: ${filename}`);
        }
        await db.query("COMMIT");
      } catch (error) {
        await db.query("ROLLBACK").catch(() => {});
        throw error;
      }
    }
    console.log("[migrate] PostgreSQL migrations complete");
  } finally {
    if (locked) await db.query("SELECT pg_advisory_unlock(79622026::bigint)").catch(() => {});
    await db.end();
  }
}

run().catch(error => {
  console.error(`[migrate] failed: ${error.message}`);
  process.exitCode = 1;
});
