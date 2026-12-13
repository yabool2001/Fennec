CREATE TABLE IF NOT EXISTS users (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    nickname TEXT NOT NULL,
    nickname_norm TEXT NOT NULL UNIQUE,
    key_hash TEXT NOT NULL UNIQUE,
    install_nonce_hash TEXT,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_users_nickname_norm ON users(nickname_norm);

CREATE INDEX IF NOT EXISTS idx_users_key_hash ON users(key_hash);

CREATE TABLE IF NOT EXISTS pairing_codes (
    user_id INTEGER PRIMARY KEY,
    code_hash TEXT NOT NULL,
    iv_base64 TEXT NOT NULL,
    encrypted_key_base64 TEXT NOT NULL,
    expires_at INTEGER NOT NULL,
    failed_attempts INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS user_progress (
    user_id INTEGER NOT NULL,
    database_id INTEGER NOT NULL,
    lesson_id INTEGER NOT NULL,
    question_id INTEGER NOT NULL,
    status INTEGER NOT NULL DEFAULT 0,
    updated_at INTEGER NOT NULL,
    PRIMARY KEY (user_id, database_id, lesson_id, question_id),
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_user_progress_updated ON user_progress(user_id, updated_at);
