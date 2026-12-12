CREATE TABLE IF NOT EXISTS eagle_business_state (
  tenant TEXT PRIMARY KEY,
  version INTEGER NOT NULL CHECK (version >= 1),
  sealed TEXT NOT NULL
) STRICT;
