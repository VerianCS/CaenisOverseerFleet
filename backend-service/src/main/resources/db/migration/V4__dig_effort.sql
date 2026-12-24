-- X-ray detection compares hidden veins found with blocks dug. Rows from older agents keep 0/false and are ignored by it.
ALTER TABLE mining_events
 ADD COLUMN digs integer NOT NULL DEFAULT 0,
 ADD COLUMN hidden_find boolean NOT NULL DEFAULT false;
