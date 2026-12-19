package com.courier.modules.ewaybill.application.gsp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Turns a request / result record into JSON for {@code eway_bill_events}, with every value
 * under a credential-like key replaced by {@code ***}, at any depth, and the text capped.
 * Our own records carry no credentials today; this is the guard for when an adapter's
 * payloads do.
 */
@Component
public class EwayBillPayloadMasker {

    static final String MASK = "***";
    static final int MAX_LENGTH = 60_000;
    private static final Pattern SENSITIVE = Pattern.compile(
            "pass(word)?|secret|token|authori[sz]ation|otp|sek|app_?key|api_?key|auth_?key|credential",
            Pattern.CASE_INSENSITIVE);

    private final ObjectMapper objectMapper;

    public EwayBillPayloadMasker(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String toMaskedJson(Object payload) {
        if (payload == null) {
            return null;
        }
        try {
            JsonNode tree = objectMapper.valueToTree(payload);
            mask(tree);
            String json = objectMapper.writeValueAsString(tree);
            return json.length() <= MAX_LENGTH ? json : json.substring(0, MAX_LENGTH) + "…(truncated)";
        } catch (Exception e) {
            // Never let logging break a call; say what could not be written instead.
            return "{\"unserializable\":\"" + payload.getClass().getSimpleName() + "\"}";
        }
    }

    static boolean isSensitive(String key) {
        return key != null && SENSITIVE.matcher(key.toLowerCase(Locale.ROOT)).find();
    }

    private static void mask(JsonNode node) {
        if (node instanceof ObjectNode object) {
            Iterator<Map.Entry<String, JsonNode>> fields = object.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (isSensitive(field.getKey()) && !field.getValue().isNull()) {
                    field.setValue(object.textNode(MASK));
                } else {
                    mask(field.getValue());
                }
            }
        } else if (node instanceof ArrayNode array) {
            array.forEach(EwayBillPayloadMasker::mask);
        }
    }
}
