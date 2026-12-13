/**
 * Weryfikacja żądań POST /api/raport w istniejącym Workerze raportów na Cloudflare
 * z użyciem ukrytego 32-znakowego klucza użytkownika (`user_key`) zamiast starego `API_KEY`.
 *
 * Aplikacja Android przesyła 32-znakowy `user_key` zarówno w nagłówku:
 *   - `X-User-Key: <32-znakowy user_key>`
 * jak i dla pełnej kompatybilności w:
 *   - `Authorization: Bearer <32-znakowy user_key>`
 *
 * Wklej poniższą funkcję pomocniczą `verifyReportUser(request, db)` do swojego Workera obsługującego
 * `POST /api/raport` (korzystającego z bazy D1 `fennec_db`) i zastąp nią stare sprawdzanie `API_KEY`.
 */

const REPORT_USER_KEY_REGEX = /^[A-Za-z0-9_-]{32}$/;

async function sha256HexForReportAuth(input) {
  const data = new TextEncoder().encode(input);
  const digest = await crypto.subtle.digest("SHA-256", data);
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

/**
 * Zwraca rekord `{ id, nickname, nickname_norm }` z tabeli `users` w bazie D1,
 * albo `null` jeśli klucz `user_key` jest niepoprawny lub konto nie istnieje.
 *
 * Uwaga: podaj jako `db` swój binding do bazy `fennec_db` w Workerze raportów (np. `env.DB`).
 */
async function verifyReportUser(request, db) {
  let rawKey = (request.headers.get("X-User-Key") || "").trim();
  if (!REPORT_USER_KEY_REGEX.test(rawKey)) {
    const auth = (request.headers.get("Authorization") || "").trim();
    if (auth.toLowerCase().startsWith("bearer ")) {
      rawKey = auth.slice(7).trim();
    }
  }
  if (!REPORT_USER_KEY_REGEX.test(rawKey)) {
    return null;
  }

  const keyHash = await sha256HexForReportAuth(rawKey);
  return await db
    .prepare("SELECT id, nickname, nickname_norm FROM users WHERE key_hash = ? LIMIT 1")
    .bind(keyHash)
    .first();
}

/*
 * PRZYKŁAD ZASTĄPIENIA STAREGO SPRAWDZANIA `API_KEY` W WORKERZE `POST /api/raport`:
 *
 * ZAMIAST STAREGO KODU:
 *   const auth = request.headers.get("Authorization");
 *   if (auth !== `Bearer ${env.API_KEY}`) {
 *     return new Response("Unauthorized", { status: 401 });
 *   }
 *
 * DAJ:
 *   const verifiedUser = await verifyReportUser(request, env.DB); // (lub Twoja nazwa bindingu do fennec_db)
 *   if (!verifiedUser) {
 *     return new Response(JSON.stringify({ ok: false, error: "unauthorized" }), {
 *       status: 401,
 *       headers: { "Content-Type": "application/json; charset=UTF-8" },
 *     });
 *   }
 *   // Dodatkowa zaleta bezpieczeństwa: nadpisz ksywkę z JSON-a oficjalną ksywką z tabeli `users`,
 *   // dzięki czemu nikt nie może podszyć się pod cudzą ksywkę w raportach:
 *   body.UserNickname = verifiedUser.nickname;
 *
 * Po tej zmianie możesz całkowicie usunąć zmienną/sekret `API_KEY` z ustawień Workera na Cloudflare.
 */
