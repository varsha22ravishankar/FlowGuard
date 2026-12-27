package com.flowguard.backend.common.controller;

import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.flowguard.backend.common.exception.GlobalExceptionHandler;
import com.flowguard.backend.config.ClockConfig;
import com.flowguard.backend.config.CorrelationIdFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = SystemInfoController.class)
@Import({ClockConfig.class, CorrelationIdFilter.class, GlobalExceptionHandler.class})
class SystemInfoControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void propagatesValidClientCorrelationId() throws Exception {
        String clientId = "req-flowguard-001";

        mockMvc.perform(get("/api/v1/system/info")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, clientId))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, clientId))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.correlationId").value(clientId))
                .andExpect(jsonPath("$.data.supportedStatuses.length()").value(6));
    }

    @Test
    void replacesUnsafeCorrelationIdHeader() throws Exception {
        String unsafeId = "invalid header with spaces!";

        mockMvc.perform(get("/api/v1/system/info")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, unsafeId))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdFilter.CORRELATION_ID_HEADER, not(unsafeId)))
                .andExpect(jsonPath("$.correlationId").value(not(unsafeId)));
    }

    @Test
    void unknownEndpointReturnsStructuredApiError() throws Exception {
        mockMvc.perform(get("/api/v1/does-not-exist")
                        .header(CorrelationIdFilter.CORRELATION_ID_HEADER, "req-404-test"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("ENDPOINT_NOT_FOUND"))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.path").value("/api/v1/does-not-exist"))
                .andExpect(jsonPath("$.correlationId").value("req-404-test"));
    }
}
