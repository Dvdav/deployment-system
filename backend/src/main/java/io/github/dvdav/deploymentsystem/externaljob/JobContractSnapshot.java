package io.github.dvdav.deploymentsystem.externaljob;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import static io.github.dvdav.deploymentsystem.externaljob.ExternalJobContractRevision.*;

final class JobContractSnapshot {
    private static final TypeReference<List<Parameter>> PARAMETERS = new TypeReference<>() {};
    private final ObjectMapper json;

    JobContractSnapshot(ObjectMapper json) {
        this.json = json;
    }

    Snapshot encode(Contract contract) {
        try {
            String content = json.writeValueAsString(canonicalize(json.valueToTree(contract.parameters())));
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return new Snapshot(content, HexFormat.of().formatHex(digest));
        } catch (JsonProcessingException | NoSuchAlgorithmException ignored) {
            throw new IllegalStateException("Could not encode the external job contract.");
        }
    }

    List<Parameter> decode(String value) {
        try {
            return List.copyOf(json.readValue(value, PARAMETERS));
        } catch (JsonProcessingException ignored) {
            throw new IllegalStateException("Could not read the external job contract.");
        }
    }

    private JsonNode canonicalize(JsonNode value) {
        if (value.isObject()) {
            var object = json.createObjectNode();
            var fields = new ArrayList<String>();
            value.fieldNames().forEachRemaining(fields::add);
            fields.stream().sorted().forEach(name -> object.set(name, canonicalize(value.get(name))));
            return object;
        }
        if (value.isArray()) {
            var array = json.createArrayNode();
            value.forEach(item -> array.add(canonicalize(item)));
            return array;
        }
        return value;
    }

    record Snapshot(String json, String hash) {}
}
