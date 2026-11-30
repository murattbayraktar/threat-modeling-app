-- v3: geçmiş review ithalatı (iş, dosya, denetim izi). Mevcut veritabanlarına da eklenir:
-- JdbcIngestionStore açılışta ingestion_job tablosu yoksa bu dosyayı çalıştırır.
CREATE TABLE ingestion_job (
  id VARCHAR(36) PRIMARY KEY,
  kind VARCHAR(30) NOT NULL,
  created_by VARCHAR(200),
  note VARCHAR(1000),
  created_at VARCHAR(40) NOT NULL,
  updated_at VARCHAR(40) NOT NULL
);
CREATE TABLE ingestion_file (
  id VARCHAR(36) PRIMARY KEY,
  job_id VARCHAR(36) NOT NULL,
  file_name VARCHAR(300) NOT NULL,
  content_type VARCHAR(200),
  size_bytes INTEGER NOT NULL,
  sha256 VARCHAR(64),
  storage_path VARCHAR(500),
  status VARCHAR(20) NOT NULL,
  status_message VARCHAR(1000),
  duplicate_of VARCHAR(36),
  metadata_json TEXT,
  created_at VARCHAR(40) NOT NULL,
  updated_at VARCHAR(40) NOT NULL
);
CREATE INDEX ix_ing_file_job ON ingestion_file (job_id);
CREATE INDEX ix_ing_file_sha ON ingestion_file (sha256);
CREATE INDEX ix_ing_file_status ON ingestion_file (status);
CREATE TABLE ingestion_event (
  id VARCHAR(36) PRIMARY KEY,
  job_id VARCHAR(36) NOT NULL,
  file_id VARCHAR(36),
  actor VARCHAR(200),
  action VARCHAR(50) NOT NULL,
  detail VARCHAR(2000),
  created_at VARCHAR(40) NOT NULL
);
CREATE INDEX ix_ing_event_job ON ingestion_event (job_id)
