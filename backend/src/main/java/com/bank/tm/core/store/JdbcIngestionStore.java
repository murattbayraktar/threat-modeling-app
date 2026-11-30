package com.bank.tm.core.store;

import com.bank.tm.core.ingestion.IngestionEvent;
import com.bank.tm.core.ingestion.IngestionFile;
import com.bank.tm.core.ingestion.IngestionJob;
import com.bank.tm.core.ingestion.IngestionKind;
import com.bank.tm.core.ingestion.IngestionStatus;
import com.bank.tm.core.ingestion.IngestionStore;
import com.bank.tm.core.ingestion.ReviewMetadata;
import com.bank.tm.core.util.Json;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static com.bank.tm.core.store.JdbcSupport.inst;
import static com.bank.tm.core.store.JdbcSupport.ts;

/**
 * İthalat tabloları (ingestion_job, ingestion_file, ingestion_event). Yalnızca standart SQL kullanır; veritabanına
 * özgü kısım classpath:db/schema-{dialect}-v3-ingestion.sql dosyasıdır. Tablolar yoksa açılışta oluşturulur.
 */
public class JdbcIngestionStore implements IngestionStore {

    private final JdbcSupport db;

    public JdbcIngestionStore(DataSource ds, String dialect) {
        this.db = new JdbcSupport(ds);
        db.runScriptIfMissing("ingestion_job", "db/schema-" + dialect + "-v3-ingestion.sql");
    }

    // ---------------------------------------------------------------- İşler

    @Override
    public void insertJob(IngestionJob j) {
        db.update("INSERT INTO ingestion_job (id, kind, created_by, note, created_at, updated_at) VALUES (?,?,?,?,?,?)",
                j.id(), j.kind().name(), j.createdBy(), j.note(), ts(j.createdAt()), ts(j.updatedAt()));
    }

    @Override
    public void touchJob(String jobId, Instant at) {
        db.update("UPDATE ingestion_job SET updated_at=? WHERE id=?", ts(at), jobId);
    }

    @Override
    public Optional<IngestionJob> findJob(String id) {
        return db.one("SELECT * FROM ingestion_job WHERE id=?", JdbcIngestionStore::job, id);
    }

    @Override
    public List<IngestionJob> listJobs() {
        return db.list("SELECT * FROM ingestion_job ORDER BY created_at DESC", JdbcIngestionStore::job);
    }

    private static IngestionJob job(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new IngestionJob(rs.getString("id"), IngestionKind.valueOf(rs.getString("kind")),
                rs.getString("created_by"), rs.getString("note"), inst(rs, "created_at"), inst(rs, "updated_at"));
    }

    // ---------------------------------------------------------------- Dosyalar

    @Override
    public void insertFile(IngestionFile f) {
        db.update("INSERT INTO ingestion_file (id, job_id, file_name, content_type, size_bytes, sha256, storage_path, "
                        + "status, status_message, duplicate_of, metadata_json, created_at, updated_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                f.id(), f.jobId(), f.fileName(), f.contentType(), f.sizeBytes(), f.sha256(), f.storagePath(),
                f.status().name(), truncate(f.statusMessage(), 1000), f.duplicateOf(), Json.write(f.metadata()),
                ts(f.createdAt()), ts(f.updatedAt()));
    }

    @Override
    public void updateFile(IngestionFile f) {
        db.update("UPDATE ingestion_file SET status=?, status_message=?, duplicate_of=?, storage_path=?, "
                        + "metadata_json=?, updated_at=? WHERE id=?",
                f.status().name(), truncate(f.statusMessage(), 1000), f.duplicateOf(), f.storagePath(),
                Json.write(f.metadata()), ts(f.updatedAt()), f.id());
    }

    @Override
    public Optional<IngestionFile> findFile(String id) {
        return db.one("SELECT * FROM ingestion_file WHERE id=?", JdbcIngestionStore::file, id);
    }

    @Override
    public List<IngestionFile> listFiles(String jobId) {
        return db.list("SELECT * FROM ingestion_file WHERE job_id=? ORDER BY created_at, id", JdbcIngestionStore::file, jobId);
    }

    @Override
    public List<IngestionFile> listFilesByStatus(IngestionStatus status) {
        return db.list("SELECT * FROM ingestion_file WHERE status=? ORDER BY created_at, id", JdbcIngestionStore::file,
                status.name());
    }

    @Override
    public Optional<IngestionFile> findContentOwner(String sha256) {
        List<IngestionFile> all = db.list("SELECT * FROM ingestion_file WHERE sha256=? ORDER BY created_at, id",
                JdbcIngestionStore::file, sha256);
        return all.stream().filter(f -> f.status().occupiesContent()).findFirst();
    }

    private static IngestionFile file(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new IngestionFile(rs.getString("id"), rs.getString("job_id"), rs.getString("file_name"),
                rs.getString("content_type"), rs.getLong("size_bytes"), rs.getString("sha256"),
                rs.getString("storage_path"), IngestionStatus.valueOf(rs.getString("status")),
                rs.getString("status_message"), rs.getString("duplicate_of"),
                Json.read(rs.getString("metadata_json"), ReviewMetadata.class), inst(rs, "created_at"),
                inst(rs, "updated_at"));
    }

    // ---------------------------------------------------------------- Denetim izi

    @Override
    public void insertEvent(IngestionEvent e) {
        db.update("INSERT INTO ingestion_event (id, job_id, file_id, actor, action, detail, created_at) VALUES (?,?,?,?,?,?,?)",
                e.id(), e.jobId(), e.fileId(), e.actor(), e.action(), truncate(e.detail(), 2000), ts(e.createdAt()));
    }

    @Override
    public List<IngestionEvent> listEvents(String jobId) {
        return db.list("SELECT * FROM ingestion_event WHERE job_id=? ORDER BY created_at, id", rs -> new IngestionEvent(
                rs.getString("id"), rs.getString("job_id"), rs.getString("file_id"), rs.getString("actor"),
                rs.getString("action"), rs.getString("detail"), inst(rs, "created_at")), jobId);
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
