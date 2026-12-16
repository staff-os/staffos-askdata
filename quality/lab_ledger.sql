-- 仅限临时空库。退款均为正数，金额单位分。
CREATE TABLE events (
 tenant bigint NOT NULL,event_id bigint NOT NULL,day date NOT NULL,
 region text NOT NULL,channel text NOT NULL,kind text NOT NULL,
 cents bigint NOT NULL,state text NOT NULL,
 PRIMARY KEY(tenant,event_id)
);
INSERT INTO events VALUES
 (0,1,'2026-12-01','华东','线上','收',2000000,'成功'),
 (0,2,'2026-12-02','华北','线下','收',1000000,'成功'),
 (0,3,'2026-12-07','华东','线上','退',1000000,'成功'),
 (0,4,'2026-12-08','华东','线下','退',2000000,'成功'),
 (0,5,'2026-12-09','华北','线下','收',9000000,'成功');
CREATE VIEW ledger AS SELECT * FROM events WHERE tenant=0 AND state='成功';
GRANT SELECT ON ledger TO lab_reader;
