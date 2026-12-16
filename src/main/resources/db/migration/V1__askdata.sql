CREATE TABLE asset (
 tenant BIGINT NOT NULL, kind varchar(30) NOT NULL, id varchar(120) NOT NULL,
 owner_id BIGINT NOT NULL, content text NOT NULL,
 modified timestamp with time zone NOT NULL DEFAULT current_timestamp,
 PRIMARY KEY(tenant,kind,id)
);
CREATE TABLE audit (
 seq bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, tenant bigint NOT NULL, actor bigint NOT NULL,
 action varchar(100) NOT NULL, outcome int NOT NULL, policy varchar(80) NOT NULL,
 happened timestamp with time zone NOT NULL DEFAULT current_timestamp
);
CREATE INDEX audit_by_tenant ON audit(tenant,seq);
CREATE TABLE sync_run(
 seq bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, tenant bigint NOT NULL, source_id varchar(100) NOT NULL,
 status varchar(30) NOT NULL, detail varchar(300) NOT NULL, happened timestamp with time zone NOT NULL DEFAULT current_timestamp
);
