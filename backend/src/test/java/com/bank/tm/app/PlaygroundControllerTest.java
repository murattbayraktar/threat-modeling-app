package com.bank.tm.app;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"tm.data-dir=target/test-data-playground", "tm.pipeline.worker-threads=1"})
@AutoConfigureMockMvc
class PlaygroundControllerTest {

    @Autowired
    MockMvc mvc;

    @Test
    void parseThenExtract() throws Exception {
        byte[] md = Files.readAllBytes(Path.of("../datasets/sample-projects/kurumsal-talimat-api/tasarim.md"));
        MvcResult parsed = mvc.perform(multipart("/api/playground/parse")
                        .file(new MockMultipartFile("file", "tasarim.md", "text/markdown", md)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.parsed.sections.length()").isNotEmpty())
                .andExpect(jsonPath("$.ocrSupplied").value(false))
                .andReturn();
        String doc = new com.fasterxml.jackson.databind.ObjectMapper().readTree(parsed.getResponse().getContentAsString())
                .get("parsed").toString();
        mvc.perform(post("/api/playground/extract").contentType("application/json")
                        .content("{\"systemName\":\"Test\",\"documents\":[" + doc + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.json.components.length()").isNotEmpty())
                .andExpect(jsonPath("$.userPrompt").isNotEmpty())
                .andExpect(jsonPath("$.rawOutput").isNotEmpty());
    }

    @Test
    void clientTextIsUsedWhenServerCannotExtract() throws Exception {
        String ocr = "Mobil uygulama API gateway üzerinden çekirdek bankacılık sistemine bağlanır. ".repeat(4);
        mvc.perform(multipart("/api/playground/parse")
                        .file(new MockMultipartFile("file", "tarama.png", "image/png", new byte[]{1, 2, 3}))
                        .param("clientText", ocr).param("clientMethod", "browser-ocr"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ocrSupplied").value(true))
                .andExpect(jsonPath("$.parsed.extractionMethod").value("client:browser-ocr"));
    }

    @Test
    void extractWithoutTextIsRejected() throws Exception {
        mvc.perform(post("/api/playground/extract").contentType("application/json")
                        .content("{\"systemName\":\"x\",\"documents\":[]}"))
                .andExpect(status().isBadRequest());
    }
}
