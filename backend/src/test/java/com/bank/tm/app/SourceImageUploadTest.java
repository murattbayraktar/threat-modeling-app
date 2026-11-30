package com.bank.tm.app;

import com.bank.tm.core.service.TmCore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"tm.data-dir=target/test-data-images", "tm.pipeline.worker-threads=1"})
@AutoConfigureMockMvc
class SourceImageUploadTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    TmCore core;

    @Test
    void metaExposesSettingAndBadImageNameIsRejected() throws Exception {
        mvc.perform(get("/api/meta"))
                .andExpect(jsonPath("$.extraction.sendSourceImages").value(false))
                .andExpect(jsonPath("$.extraction.maxSourceImages").value(4));
        mvc.perform(multipart("/api/reviews")
                        .file(new MockMultipartFile("files", "a.md", "text/markdown", "# a".getBytes()))
                        .file(new MockMultipartFile("sourceImages", "../x.jpg", "image/jpeg", new byte[]{1}))
                        .param("meta", "{\"title\":\"x\"}"))
                .andExpect(status().isBadRequest());
    }
}
