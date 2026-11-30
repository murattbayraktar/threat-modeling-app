package com.bank.tm.app;

import com.bank.tm.core.IngestionTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"tm.data-dir=target/test-data-ingestion", "tm.pipeline.worker-threads=1"})
@AutoConfigureMockMvc
class IngestionApiTest {

    private static final String META = """
            {"note":"api testi","defaults":{"projectCode":"PRJ-9","projectName":"API Projesi","projectType":"web",
             "dataClassification":"Gizli","ragAllowed":true,"evalHoldout":false},"files":{}}""";

    @Autowired
    MockMvc mvc;

    @Test
    void uploadsBatchAndReadsItBack() throws Exception {
        byte[] content = IngestionTestSupport.docx("api " + System.nanoTime());
        MockMultipartFile file = new MockMultipartFile("files", "review.docx", "application/octet-stream", content);
        String body = mvc.perform(multipart("/api/ingestion/review-batches").file(file).param("meta", META)
                        .header("X-User", "murat"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.files.length()").value(1))
                .andExpect(jsonPath("$.files[0].status").value("UPLOADED"))
                .andExpect(jsonPath("$.files[0].metadata.projectCode").value("PRJ-9"))
                .andExpect(jsonPath("$.job.createdBy").value("murat"))
                .andReturn().getResponse().getContentAsString();
        String jobId = com.bank.tm.core.util.Json.tree(body).path("job").path("id").asText();
        String fileId = com.bank.tm.core.util.Json.tree(body).path("files").get(0).path("id").asText();

        mvc.perform(get("/api/ingestion/jobs/" + jobId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.counts.UPLOADED").value(1));
        mvc.perform(get("/api/ingestion/jobs")).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").exists());
        mvc.perform(get("/api/ingestion/jobs/" + jobId + "/events")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
        mvc.perform(get("/api/ingestion/files/" + fileId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UPLOADED"));
        mvc.perform(get("/api/ingestion/files").param("status", "UPLOADED")).andExpect(status().isOk());

        // Aynı içerik yeniden yüklenirse tekrar olarak işaretlenir
        mvc.perform(multipart("/api/ingestion/review-batches").file(file).param("meta", META))
                .andExpect(status().isOk()).andExpect(jsonPath("$.files[0].status").value("DUPLICATE"));
    }

    @Test
    void precheckAndErrorResponses() throws Exception {
        mvc.perform(post("/api/ingestion/precheck").contentType("application/json")
                        .content("[{\"fileName\":\"x.docx\",\"sha256\":\"" + "0".repeat(64) + "\"}]"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].duplicate").value(false));
        mvc.perform(post("/api/ingestion/precheck").contentType("application/json")
                        .content("[{\"fileName\":\"x.docx\",\"sha256\":\"kısa\"}]"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/ingestion/jobs/yok")).andExpect(status().isNotFound());
        MockMultipartFile bad = new MockMultipartFile("files", "kotu.exe", "application/octet-stream", new byte[]{1, 2});
        mvc.perform(multipart("/api/ingestion/review-batches").file(bad).param("meta", META))
                .andExpect(status().isOk()).andExpect(jsonPath("$.files[0].status").value("REJECTED"));
        MockMultipartFile ok = new MockMultipartFile("files", "a.txt", "text/plain", "a".getBytes());
        mvc.perform(multipart("/api/ingestion/review-batches").file(ok).param("meta", "{bozuk"))
                .andExpect(status().isBadRequest());
    }
}
