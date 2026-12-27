package com.flowguard.backend.modules.idempotency.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.DecimalNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.flowguard.backend.common.exception.BadRequestException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Component;

/**
 * Produces a deterministic canonical JSON representation and SHA-256 hex digest for
 * incoming request payloads. Normalizes JSON key ordering and numeric decimal scale
 * (e.g., {@code 100.0} vs {@code 100.00}) so semantically identical retries match while
 * any meaningful payload or endpoint mutation produces a distinct hash.
 */
@Component
public class RequestHashCalculator {

    private final ObjectMapper canonicalMapper;

    public RequestHashCalculator(ObjectMapper objectMapper) {
        this.canonicalMapper = objectMapper.copy()
                .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);
    }

    public CanonicalRequest fingerprint(String endpoint, Object payload) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("endpoint", endpoint);
        envelope.put("payload", payload);

        JsonNode tree = canonicalMapper.valueToTree(envelope);
        JsonNode normalized = normalizeNode(tree);

        String canonicalJson;
        try {
            canonicalJson = canonicalMapper.writeValueAsString(normalized);
        } catch (JsonProcessingException ex) {
            throw new BadRequestException("Unable to serialize request payload for idempotency hashing");
        }

        return new CanonicalRequest(canonicalJson, sha256Hex(canonicalJson));
    }

    private JsonNode normalizeNode(JsonNode node) {
        if (node == null || node.isNull()) {
            return node;
        }
        if (node.isObject()) {
            TreeMap<String, JsonNode> sorted = new TreeMap<>();
            node.fields().forEachRemaining(entry -> sorted.put(entry.getKey(), normalizeNode(entry.getValue())));
            ObjectNode result = canonicalMapper.createObjectNode();
            sorted.forEach(result::set);
            return result;
        }
        if (node.isArray()) {
            ArrayNode array = canonicalMapper.createArrayNode();
            node.forEach(item -> array.add(normalizeNode(item)));
            return array;
        }
        if (node.isFloatingPointNumber() || node.isBigDecimal()) {
            BigDecimal normalized = node.decimalValue().stripTrailingZeros();
            if (normalized.scale() < 0) {
                normalized = normalized.setScale(0);
            }
            return DecimalNode.valueOf(normalized);
        }
        if (node.isTextual()) {
            return TextNode.valueOf(node.textValue().trim());
        }
        return node;
    }

    private String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }

    public record CanonicalRequest(String canonicalJson, String sha256Hex) {
    }
}
