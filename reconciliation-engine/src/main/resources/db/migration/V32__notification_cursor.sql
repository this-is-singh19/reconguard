-- G5.7: durable NotificationWatcher position so a restart does not skip (or replay) events.
CREATE TABLE IF NOT EXISTS notification_cursor (
    name       VARCHAR(64) PRIMARY KEY,
    last_poll  TIMESTAMP NOT NULL
);
