-- Human verdicts on alerts. Existing alerts start OPEN; V2's table-level grants already cover new columns.
ALTER TABLE anomaly_alerts
 ADD COLUMN review_status varchar(16) NOT NULL DEFAULT 'OPEN' CHECK (review_status IN ('OPEN','CONFIRMED','FALSE_POSITIVE')),
 ADD COLUMN reviewed_by varchar(64),
 ADD COLUMN reviewed_at timestamptz,
 ADD COLUMN review_note varchar(500);
