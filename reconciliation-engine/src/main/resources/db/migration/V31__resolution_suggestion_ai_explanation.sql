-- G4.8: advisory RAG explanation (JSON {explanation, action, confidence}); nullable, never drives status/auto_applied.
ALTER TABLE resolution_suggestions ADD COLUMN IF NOT EXISTS ai_explanation TEXT;
