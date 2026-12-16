CREATE TABLE ledger (
  tenant INTEGER NOT NULL, event_id INTEGER NOT NULL,
  day TEXT NOT NULL, region TEXT NOT NULL, channel TEXT NOT NULL,
  kind TEXT NOT NULL CHECK(kind IN ('收','退')),
  cents INTEGER NOT NULL CHECK(cents >= 0), state TEXT NOT NULL,
  PRIMARY KEY (tenant,event_id)
) STRICT;
CREATE TABLE snapshot (
  tenant INTEGER PRIMARY KEY, batch TEXT NOT NULL, start_day TEXT NOT NULL,
  end_exclusive TEXT NOT NULL, complete INTEGER NOT NULL CHECK(complete IN (0,1))
) STRICT;
CREATE INDEX ledger_scope ON ledger(tenant,region,day);
