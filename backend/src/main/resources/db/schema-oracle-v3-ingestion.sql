-- v3: geçmiş review ithalatı (iş, dosya, denetim izi). Mevcut veritabanlarına da eklenir:
-- JdbcIngestionStore açılışta ingestion_job tablosu yoksa bu dosyayı çalıştırır.
CREATE TABLE ingestion_job (
  id VARCHAR2(36) PRIMARY KEY,
  kind VARCHAR2(30) NOT NULL,
  created_by VARCHAR2(200),
  note VARCHAR2(1000),
  created_at VARCHAR2(40) NOT NULL,
  updated_at VARCHAR2(40) NOT NULL
);
CREATE TABLE ingestion_file (
  id VARCHAR2(36) PRIMARY KEY,
  job_id VARCHAR2(36) NOT NULL,
  file_name VARCHAR2(300) NOT NULL,
  content_type VARCHAR2(200),
  size_bytes NUMBER(19) NOT NULL,
  sha256 VARCHAR2(64),
  storage_path VARCHAR2(500),
  status VARCHAR2(20) NOT NULL,
  status_message VARCHAR2(1000),
  duplicate_of VARCHAR2(36),
  metadata_json CLOB,
  created_at VARCHAR2(40) NOT NULL,
  updated_at VARCHAR2(40) NOT NULL
);
CREATE INDEX ix_ing_file_job ON ingestion_file (job_id);
CREATE INDEX ix_ing_file_sha ON ingestion_file (sha256);
CREATE INDEX ix_ing_file_status ON ingestion_file (status);
CREATE TABLE ingestion_event (
  id VARCHAR2(36) PRIMARY KEY,
  job_id VARCHAR2(36) NOT NULL,
  file_id VARCHAR2(36),
  actor VARCHAR2(200),
  action VARCHAR2(50) NOT NULL,
  detail VARCHAR2(2000),
  created_at VARCHAR2(40) NOT NULL
);
CREATE INDEX ix_ing_event_job ON ingestion_event (job_id)
