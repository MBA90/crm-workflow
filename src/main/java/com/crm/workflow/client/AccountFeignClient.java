package com.crm.workflow.client;

import com.crm.workflow.config.OAuth2FeignClientConfig;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.Map;
import java.util.UUID;

@FeignClient(name = "crm-account", url = "${clients.crm-account.base-url}", configuration = OAuth2FeignClientConfig.class)
public interface AccountFeignClient {

    @PostMapping("/api/accounts")
    JsonNode createAccount(@RequestBody JsonNode accountPayload);

    @PostMapping("/api/processed-events")
    void markProcessed(@RequestBody Map<String, String> body);

        @GetMapping("/api/processed-events/{eventId}")
    void getProcessedEvent(@PathVariable("eventId") UUID eventId);
}
