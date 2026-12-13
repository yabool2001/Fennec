/**
 * Obsługa endpointów kont użytkownika, parowania urządzeń i synchronizacji progresu Fennec w Cloudflare Worker (baza D1 `env.DB`):
 *   - GET    /api/user/check?nickname=...   -> sprawdzanie dostępności ksywki
 *   - POST   /api/user/register             -> rejestracja ksywki + generowanie 32-znakowego klucza CSPRNG
 *   - PUT    /api/user/nickname             -> zmiana ksywki (uwierzytelniona nagłówkiem X-User-Key)
 *   - DELETE /api/user                      -> usunięcie konta i wszystkich danych użytkownika na serwerze
 *   - POST   /api/user/pair-code            -> wygenerowanie jednorazowego 6-cyfrowego kodu ważnego 15 minut (z X-User-Key)
 *   - POST   /api/user/pair-claim           -> podłączenie drugiego urządzenia po ksywce + 6-cyfrowym kodzie
 *   - POST   /api/user/progress/sync        -> dwukierunkowa synchronizacja progresu i last_visit_end_time (Last-Write-Wins po czasie)
 *   - GET    /api/user/progress?since=...   -> pobranie zmian progresu od zadanego znacznika czasu UTC (ms)
 *
 * Konwencja w tabeli `user_progress (user_id, database_id, lesson_id, question_id, status, updated_at)`:
 *   - `question_id > 0`: poziom opanowania pytania (`status` 0..5, `updated_at` w ms UTC)
 *   - `question_id = 0`: czas ostatniego opuszczenia slajdu `last_visit_end_time` (`status = 1` oznacza obecny czas = `updated_at` w ms UTC;
 *                        `status = 0` oznacza wyczyszczenie `last_visit_end_time` np. przez „Resetuj progres” w chwili `updated_at`).
 */

const MIN_NICKNAME_LENGTH = 2;
const MAX_NICKNAME_LENGTH = 20;
const ALLOWED_NICKNAME_REGEX = /^[\p{L}\p{N} _-]+$/u;
const USER_KEY_REGEX = /^[A-Za-z0-9_-]{32}$/;
const PAIR_CODE_REGEX = /^\d{6}$/;

const RETRY_WINDOW_SECONDS = 120;
const PAIRING_CODE_TTL_SECONDS = 15 * 60; // 15 minut
const MAX_PAIRING_FAILED_ATTEMPTS = 5;

function jsonResponse(body, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=UTF-8",
      "Cache-Control": "no-store",
    },
  });
}

function normalizeNickname(raw) {
  if (typeof raw !== "string") return "";
  return raw.trim().replace(/\s+/g, " ");
}

function isValidNickname(normalized) {
  return (
    normalized.length >= MIN_NICKNAME_LENGTH &&
    normalized.length <= MAX_NICKNAME_LENGTH &&
    ALLOWED_NICKNAME_REGEX.test(normalized)
  );
}

function bytesToBase64(bytes) {
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary);
}

function base64ToBytes(b64) {
  const binary = atob(b64);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i);
  }
  return bytes;
}

/**
 * Generuje kryptograficznie bezpieczny 32-znakowy klucz Base64URL (24 losowe bajty = 192 bity entropii).
 */
function generate32CharUserKey() {
  const bytes = new Uint8Array(24);
  crypto.getRandomValues(bytes);
  return bytesToBase64(bytes)
    .replace(/\+/g, "-")
    .replace(/\//g, "_")
    .replace(/=+$/g, "");
}

/**
 * Generuje jednorodnie losowy 6-cyfrowy kod parowania ("000000"–"999999") bez błędu modulo (rejection sampling).
 */
function generate6DigitPairingCode() {
  const maxUnbiased = 4_294_000_000; // największa wielokrotność 1_000_000 mieszcząca się w Uint32
  const buf = new Uint32Array(1);
  while (true) {
    crypto.getRandomValues(buf);
    if (buf[0] < maxUnbiased) {
      return String(buf[0] % 1_000_000).padStart(6, "0");
    }
  }
}

async function sha256Bytes(input) {
  const data = new TextEncoder().encode(input);
  const digest = await crypto.subtle.digest("SHA-256", data);
  return new Uint8Array(digest);
}

async function sha256Hex(input) {
  const bytes = await sha256Bytes(input);
  return Array.from(bytes)
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

function timingSafeEqualString(a, b) {
  if (typeof a !== "string" || typeof b !== "string" || a.length !== b.length) {
    return false;
  }
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

async function derivePairingAesKey(nicknameNorm, pairCode, usage) {
  const rawKeyMaterial = await sha256Bytes(
    `fennec-pair-aes-v1:${nicknameNorm}:${pairCode}`
  );
  return crypto.subtle.importKey(
    "raw",
    rawKeyMaterial,
    { name: "AES-GCM" },
    false,
    [usage]
  );
}

async function encryptUserKeyWithPairCode(userKey, nicknameNorm, pairCode) {
  const iv = new Uint8Array(12);
  crypto.getRandomValues(iv);
  const aesKey = await derivePairingAesKey(nicknameNorm, pairCode, "encrypt");
  const plaintext = new TextEncoder().encode(userKey);
  const ciphertext = await crypto.subtle.encrypt(
    { name: "AES-GCM", iv },
    aesKey,
    plaintext
  );
  return {
    ivBase64: bytesToBase64(iv),
    encryptedKeyBase64: bytesToBase64(new Uint8Array(ciphertext)),
  };
}

async function decryptUserKeyWithPairCode(
  ivBase64,
  encryptedKeyBase64,
  nicknameNorm,
  pairCode
) {
  const iv = base64ToBytes(ivBase64);
  const ciphertext = base64ToBytes(encryptedKeyBase64);
  const aesKey = await derivePairingAesKey(nicknameNorm, pairCode, "decrypt");
  const decrypted = await crypto.subtle.decrypt(
    { name: "AES-GCM", iv },
    aesKey,
    ciphertext
  );
  return new TextDecoder().decode(decrypted).trim();
}

/**
 * Odczytuje 32-znakowy user_key z nagłówka `X-User-Key` lub `Authorization: Bearer <user_key>`.
 */
export function extractUserKeyFromRequest(request) {
  const direct = (request.headers.get("X-User-Key") || "").trim();
  if (USER_KEY_REGEX.test(direct)) {
    return direct;
  }
  const authHeader = (request.headers.get("Authorization") || "").trim();
  if (authHeader.toLowerCase().startsWith("bearer ")) {
    const bearerToken = authHeader.slice(7).trim();
    if (USER_KEY_REGEX.test(bearerToken)) {
      return bearerToken;
    }
  }
  return null;
}

/**
 * Weryfikuje klucz `user_key` po SHA-256 w tabeli `users` (wspólna funkcja dla kont oraz POST /api/raport).
 */
export async function authenticateUserByKey(request, db) {
  const rawKey = extractUserKeyFromRequest(request);
  if (!rawKey) return null;
  const keyHash = await sha256Hex(rawKey);
  const user = await db
    .prepare(
      "SELECT id, nickname, nickname_norm, key_hash FROM users WHERE key_hash = ? LIMIT 1"
    )
    .bind(keyHash)
    .first();
  if (!user) return null;
  return { user, rawKey };
}

export async function handleUserAccountRoutes(request, env) {
  const url = new URL(request.url);
  const path = url.pathname.replace(/\/+$/, "");
  const method = request.method.toUpperCase();

  // 1. GET /api/user/check?nickname=...
  if (method === "GET" && path === "/api/user/check") {
    const normalized = normalizeNickname(url.searchParams.get("nickname") || "");
    if (!isValidNickname(normalized)) {
      return jsonResponse({ ok: true, nickname: normalized, available: false }, 200);
    }
    const existing = await env.DB.prepare(
      "SELECT 1 FROM users WHERE nickname_norm = ? LIMIT 1"
    )
      .bind(normalized.toLowerCase())
      .first();

    return jsonResponse(
      {
        ok: true,
        nickname: normalized,
        available: !existing,
      },
      200
    );
  }

  // 2. POST /api/user/register
  if (method === "POST" && path === "/api/user/register") {
    let payload;
    try {
      payload = await request.json();
    } catch {
      return jsonResponse({ ok: false, error: "invalid_json" }, 400);
    }

    const normalized = normalizeNickname(payload?.nickname || "");
    if (!isValidNickname(normalized)) {
      return jsonResponse({ ok: false, error: "invalid_nickname" }, 400);
    }

    const nicknameNorm = normalized.toLowerCase();
    const rawNonce =
      typeof payload?.install_nonce === "string" ? payload.install_nonce.trim() : "";
    const nonceHash = rawNonce ? await sha256Hex(rawNonce) : null;
    const nowSec = Math.floor(Date.now() / 1000);

    const userKey = generate32CharUserKey();
    const keyHash = await sha256Hex(userKey);

    try {
      await env.DB.prepare(
        `INSERT INTO users (nickname, nickname_norm, key_hash, install_nonce_hash, created_at, updated_at)
         VALUES (?, ?, ?, ?, ?, ?)`
      )
        .bind(normalized, nicknameNorm, keyHash, nonceHash, nowSec, nowSec)
        .run();

      return jsonResponse(
        {
          ok: true,
          nickname: normalized,
          user_key: userKey,
        },
        201
      );
    } catch {
      // Sprawdź, czy to ponowienie tego samego żądania po zerwaniu połączenia
      if (nonceHash) {
        const existing = await env.DB.prepare(
          "SELECT id, install_nonce_hash, created_at FROM users WHERE nickname_norm = ? LIMIT 1"
        )
          .bind(nicknameNorm)
          .first();

        if (
          existing &&
          existing.install_nonce_hash === nonceHash &&
          nowSec - existing.created_at <= RETRY_WINDOW_SECONDS
        ) {
          await env.DB.prepare(
            "UPDATE users SET key_hash = ?, updated_at = ? WHERE id = ?"
          )
            .bind(keyHash, nowSec, existing.id)
            .run();

          return jsonResponse(
            {
              ok: true,
              nickname: normalized,
              user_key: userKey,
            },
            200
          );
        }
      }
      return jsonResponse({ ok: false, error: "nickname_taken" }, 409);
    }
  }

  // 3. PUT /api/user/nickname
  if (method === "PUT" && path === "/api/user/nickname") {
    const rawKey = (request.headers.get("X-User-Key") || "").trim();
    if (!USER_KEY_REGEX.test(rawKey)) {
      return jsonResponse({ ok: false, error: "unauthorized" }, 401);
    }

    let payload;
    try {
      payload = await request.json();
    } catch {
      return jsonResponse({ ok: false, error: "invalid_json" }, 400);
    }

    const normalized = normalizeNickname(payload?.nickname || "");
    if (!isValidNickname(normalized)) {
      return jsonResponse({ ok: false, error: "invalid_nickname" }, 400);
    }

    const keyHash = await sha256Hex(rawKey);
    const user = await env.DB.prepare(
      "SELECT id, nickname_norm FROM users WHERE key_hash = ? LIMIT 1"
    )
      .bind(keyHash)
      .first();

    if (!user) {
      return jsonResponse({ ok: false, error: "not_found" }, 404);
    }

    const newNorm = normalized.toLowerCase();
    const nowSec = Math.floor(Date.now() / 1000);

    try {
      await env.DB.batch([
        env.DB.prepare(
          "UPDATE users SET nickname = ?, nickname_norm = ?, updated_at = ? WHERE id = ?"
        ).bind(normalized, newNorm, nowSec, user.id),
        env.DB.prepare("DELETE FROM pairing_codes WHERE user_id = ?").bind(user.id),
      ]);

      return jsonResponse({ ok: true, nickname: normalized }, 200);
    } catch {
      return jsonResponse({ ok: false, error: "nickname_taken" }, 409);
    }
  }

  // 4. POST /api/user/pair-code (Urządzenie A generuje jednorazowy 6-cyfrowy kod ważny 15 minut)
  if (method === "POST" && path === "/api/user/pair-code") {
    const rawKey = (request.headers.get("X-User-Key") || "").trim();
    if (!USER_KEY_REGEX.test(rawKey)) {
      return jsonResponse({ ok: false, error: "unauthorized" }, 401);
    }

    const keyHash = await sha256Hex(rawKey);
    const user = await env.DB.prepare(
      "SELECT id, nickname, nickname_norm FROM users WHERE key_hash = ? LIMIT 1"
    )
      .bind(keyHash)
      .first();

    if (!user) {
      return jsonResponse({ ok: false, error: "not_found" }, 404);
    }

    const pairCode = generate6DigitPairingCode();
    const codeHash = await sha256Hex(
      `fennec-pair-code-v1:${user.nickname_norm}:${pairCode}`
    );
    const { ivBase64, encryptedKeyBase64 } = await encryptUserKeyWithPairCode(
      rawKey,
      user.nickname_norm,
      pairCode
    );

    const nowSec = Math.floor(Date.now() / 1000);
    const expiresAt = nowSec + PAIRING_CODE_TTL_SECONDS;

    await env.DB.prepare(
      `INSERT OR REPLACE INTO pairing_codes
       (user_id, code_hash, iv_base64, encrypted_key_base64, expires_at, failed_attempts, created_at)
       VALUES (?, ?, ?, ?, ?, 0, ?)`
    )
      .bind(user.id, codeHash, ivBase64, encryptedKeyBase64, expiresAt, nowSec)
      .run();

    return jsonResponse(
      {
        ok: true,
        nickname: user.nickname,
        pair_code: pairCode,
        expires_in_seconds: PAIRING_CODE_TTL_SECONDS,
        expires_at: expiresAt,
      },
      200
    );
  }

  // 5. POST /api/user/pair-claim (Urządzenie B odbiera 32-znakowy klucz po podaniu ksywki + 6-cyfrowego kodu)
  if (method === "POST" && path === "/api/user/pair-claim") {
    let payload;
    try {
      payload = await request.json();
    } catch {
      return jsonResponse({ ok: false, error: "invalid_json" }, 400);
    }

    const normalized = normalizeNickname(payload?.nickname || "");
    const pairCode =
      typeof payload?.pair_code === "string"
        ? payload.pair_code.replace(/\s+/g, "")
        : "";

    if (!isValidNickname(normalized) || !PAIR_CODE_REGEX.test(pairCode)) {
      return jsonResponse({ ok: false, error: "invalid_input" }, 400);
    }

    const nicknameNorm = normalized.toLowerCase();
    const user = await env.DB.prepare(
      "SELECT id, nickname, nickname_norm, key_hash FROM users WHERE nickname_norm = ? LIMIT 1"
    )
      .bind(nicknameNorm)
      .first();

    if (!user) {
      return jsonResponse({ ok: false, error: "invalid_code_or_nickname" }, 401);
    }

    const pairing = await env.DB.prepare(
      `SELECT code_hash, iv_base64, encrypted_key_base64, expires_at, failed_attempts
       FROM pairing_codes WHERE user_id = ? LIMIT 1`
    )
      .bind(user.id)
      .first();

    if (!pairing) {
      return jsonResponse({ ok: false, error: "invalid_code_or_nickname" }, 401);
    }

    const nowSec = Math.floor(Date.now() / 1000);
    if (nowSec > pairing.expires_at) {
      await env.DB.prepare("DELETE FROM pairing_codes WHERE user_id = ?")
        .bind(user.id)
        .run();
      return jsonResponse({ ok: false, error: "code_expired" }, 410);
    }

    const expectedCodeHash = await sha256Hex(
      `fennec-pair-code-v1:${user.nickname_norm}:${pairCode}`
    );

    if (!timingSafeEqualString(expectedCodeHash, pairing.code_hash)) {
      const nextAttempts = (pairing.failed_attempts || 0) + 1;
      if (nextAttempts >= MAX_PAIRING_FAILED_ATTEMPTS) {
        await env.DB.prepare("DELETE FROM pairing_codes WHERE user_id = ?")
          .bind(user.id)
          .run();
      } else {
        await env.DB.prepare(
          "UPDATE pairing_codes SET failed_attempts = ? WHERE user_id = ?"
        )
          .bind(nextAttempts, user.id)
          .run();
      }
      return jsonResponse({ ok: false, error: "invalid_code_or_nickname" }, 401);
    }

    // Atomowe, natychmiastowe skasowanie jednorazowego kodu parowania
    const deleteResult = await env.DB.prepare(
      "DELETE FROM pairing_codes WHERE user_id = ? AND code_hash = ?"
    )
      .bind(user.id, pairing.code_hash)
      .run();

    if (!deleteResult?.meta?.changes) {
      return jsonResponse({ ok: false, error: "invalid_code_or_nickname" }, 401);
    }

    let decryptedUserKey;
    try {
      decryptedUserKey = await decryptUserKeyWithPairCode(
        pairing.iv_base64,
        pairing.encrypted_key_base64,
        user.nickname_norm,
        pairCode
      );
    } catch {
      return jsonResponse({ ok: false, error: "decryption_failed" }, 500);
    }

    const verifyHash = await sha256Hex(decryptedUserKey);
    if (!timingSafeEqualString(verifyHash, user.key_hash)) {
      return jsonResponse({ ok: false, error: "key_mismatch" }, 500);
    }

    return jsonResponse(
      {
        ok: true,
        nickname: user.nickname,
        user_key: decryptedUserKey,
      },
      200
    );
  }

  // 6. DELETE /api/user
  if (method === "DELETE" && path === "/api/user") {
    const rawKey = (request.headers.get("X-User-Key") || "").trim();
    if (!USER_KEY_REGEX.test(rawKey)) {
      return jsonResponse({ ok: false, error: "unauthorized" }, 401);
    }

    const keyHash = await sha256Hex(rawKey);
    const user = await env.DB.prepare(
      "SELECT id, nickname, nickname_norm FROM users WHERE key_hash = ? LIMIT 1"
    )
      .bind(keyHash)
      .first();

    if (!user) {
      return jsonResponse({ ok: true, deleted: false }, 404);
    }

    await env.DB.batch([
      env.DB.prepare("DELETE FROM pairing_codes WHERE user_id = ?").bind(user.id),
      env.DB.prepare("DELETE FROM user_progress WHERE user_id = ?").bind(user.id),
      env.DB.prepare("DELETE FROM users WHERE id = ?").bind(user.id),
    ]);

    for (const table of ["reports", "raporty", "session_reports"]) {
      try {
        await env.DB.prepare(
          `DELETE FROM ${table} WHERE LOWER(UserNickname) = ?`
        )
          .bind(user.nickname_norm)
          .run();
      } catch {
        // Tabela nie występuje pod tą nazwą — pomijamy.
      }
    }

    return jsonResponse({ ok: true, deleted: true }, 200);
  }

  // 7. GET /api/user/progress?since=...
  if (method === "GET" && path === "/api/user/progress") {
    const authResult = await authenticateUserByKey(request, env.DB);
    if (!authResult) {
      return jsonResponse({ ok: false, error: "unauthorized" }, 401);
    }

    const rawSince = Number(url.searchParams.get("since") || "0");
    const sinceMs =
      Number.isFinite(rawSince) && rawSince > 0 ? Math.floor(rawSince) : 0;
    const serverNowMs = Date.now();

    const rowsResult =
      sinceMs > 0
        ? await env.DB.prepare(
            `SELECT database_id AS db, lesson_id AS l, question_id AS q, status AS s, updated_at AS t
             FROM user_progress
             WHERE user_id = ? AND updated_at >= ?
             ORDER BY updated_at ASC`
          )
            .bind(authResult.user.id, sinceMs)
            .all()
        : await env.DB.prepare(
            `SELECT database_id AS db, lesson_id AS l, question_id AS q, status AS s, updated_at AS t
             FROM user_progress
             WHERE user_id = ?
             ORDER BY updated_at ASC`
          )
            .bind(authResult.user.id)
            .all();

    return jsonResponse(
      {
        ok: true,
        server_now_ms: serverNowMs,
        items: rowsResult?.results || [],
      },
      200
    );
  }

  // 8. POST /api/user/progress/sync (dwukierunkowa synchronizacja progresu pytań i last_visit_end_time)
  // Priorytet ma zawsze nowszy czas `updated_at` (Last-Write-Wins), nawet jeśli nowszy status jest mniejszy (np. po resecie 5 -> 0).
  if (method === "POST" && path === "/api/user/progress/sync") {
    const authResult = await authenticateUserByKey(request, env.DB);
    if (!authResult) {
      return jsonResponse({ ok: false, error: "unauthorized" }, 401);
    }

    let payload;
    try {
      payload = await request.json();
    } catch {
      return jsonResponse({ ok: false, error: "invalid_json" }, 400);
    }

    const serverNowMs = Date.now();
    const maxAllowedAgeMs = 365 * 24 * 60 * 60 * 1000; // 1 rok
    const rawSince = Number(payload?.since ?? 0);
    const requestedSinceMs =
      Number.isFinite(rawSince) && rawSince > 0 ? Math.floor(rawSince) : 0;

    const rawChanges = Array.isArray(payload?.changes) ? payload.changes : [];
    const dedupedChanges = new Map();
    let minIncomingTs = serverNowMs;

    for (const entry of rawChanges) {
      if (!entry || typeof entry !== "object") continue;
      const dbId = Number(entry.db);
      const lessonId = Number(entry.l);
      const questionId = Number(entry.q);
      const statusVal = Number(entry.s);

      if (
        !Number.isInteger(dbId) ||
        dbId <= 0 ||
        !Number.isInteger(lessonId) ||
        lessonId <= 0 ||
        !Number.isInteger(questionId) ||
        questionId < 0 ||
        !Number.isInteger(statusVal)
      ) {
        continue;
      }

      if (questionId === 0) {
        if (statusVal !== 0 && statusVal !== 1) continue;
      } else if (statusVal < 0 || statusVal > 10) {
        continue;
      }

      let effectiveTs;
      if (
        typeof entry.age_ms === "number" &&
        Number.isFinite(entry.age_ms) &&
        entry.age_ms >= 0
      ) {
        const clampedAge = Math.min(Math.floor(entry.age_ms), maxAllowedAgeMs);
        effectiveTs = Math.max(1, serverNowMs - clampedAge);
      } else if (
        typeof entry.t === "number" &&
        Number.isFinite(entry.t) &&
        entry.t > 0
      ) {
        effectiveTs = Math.max(1, Math.min(Math.floor(entry.t), serverNowMs));
      } else {
        effectiveTs = serverNowMs;
      }

      const mapKey = `${dbId}:${lessonId}:${questionId}`;
      const prev = dedupedChanges.get(mapKey);
      if (!prev || effectiveTs >= prev.t) {
        dedupedChanges.set(mapKey, {
          db: dbId,
          l: lessonId,
          q: questionId,
          s: statusVal,
          t: effectiveTs,
        });
      }
      if (effectiveTs < minIncomingTs) {
        minIncomingTs = effectiveTs;
      }
    }

    const changesList = Array.from(dedupedChanges.values());
    if (changesList.length > 0) {
      const upsertSql = `INSERT INTO user_progress (user_id, database_id, lesson_id, question_id, status, updated_at)
        VALUES (?, ?, ?, ?, ?, ?)
        ON CONFLICT(user_id, database_id, lesson_id, question_id) DO UPDATE SET
          status = excluded.status,
          updated_at = excluded.updated_at
        WHERE excluded.updated_at >= user_progress.updated_at`;

      const chunkSize = 80;
      for (let offset = 0; offset < changesList.length; offset += chunkSize) {
        const chunk = changesList.slice(offset, offset + chunkSize);
        const statements = chunk.map((item) =>
          env.DB.prepare(upsertSql).bind(
            authResult.user.id,
            item.db,
            item.l,
            item.q,
            item.s,
            item.t
          )
        );
        await env.DB.batch(statements);
      }
    }

    const safetyOverlapMs = 5000;
    const effectiveQuerySince =
      requestedSinceMs <= 0
        ? 0
        : Math.max(
            0,
            (changesList.length > 0
              ? Math.min(requestedSinceMs, minIncomingTs)
              : requestedSinceMs) - safetyOverlapMs
          );

    const rowsResult =
      effectiveQuerySince > 0
        ? await env.DB.prepare(
            `SELECT database_id AS db, lesson_id AS l, question_id AS q, status AS s, updated_at AS t
             FROM user_progress
             WHERE user_id = ? AND updated_at >= ?
             ORDER BY updated_at ASC`
          )
            .bind(authResult.user.id, effectiveQuerySince)
            .all()
        : await env.DB.prepare(
            `SELECT database_id AS db, lesson_id AS l, question_id AS q, status AS s, updated_at AS t
             FROM user_progress
             WHERE user_id = ?
             ORDER BY updated_at ASC`
          )
            .bind(authResult.user.id)
            .all();

    return jsonResponse(
      {
        ok: true,
        server_now_ms: serverNowMs,
        items: rowsResult?.results || [],
      },
      200
    );
  }

  return null;
}

export default {
  async fetch(request, env) {
    if (!env || !env.DB) {
      return jsonResponse(
        {
          ok: false,
          error: "missing_db_binding",
          message: "Brak podpiętej bazy D1 pod zmienną DB w ustawieniach Workera.",
        },
        500
      );
    }

    try {
      const response = await handleUserAccountRoutes(request, env);
      if (response) {
        return response;
      }
      return jsonResponse({ ok: false, error: "not_found" }, 404);
    } catch (err) {
      return jsonResponse(
        {
          ok: false,
          error: "internal_error",
          message: err instanceof Error ? err.message : "Unexpected error",
        },
        500
      );
    }
  },
};

