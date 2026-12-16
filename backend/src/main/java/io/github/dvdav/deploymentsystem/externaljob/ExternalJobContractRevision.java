package io.github.dvdav.deploymentsystem.externaljob;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;

public record ExternalJobContractRevision(UUID id, UUID jobDefinitionId, long typeRevision,
                                          ExternalJobDefinition.JobType jobType, String branch, long revision,
                                          List<Parameter> parameters, String hash, Instant syncedAt) {
    public record Contract(List<Parameter> parameters) {
        public Contract {
            var names = new HashSet<String>();
            parameters = parameters.stream().sorted(Comparator.comparing(Parameter::name)).toList();
            for (Parameter parameter : parameters) {
                if (!names.add(parameter.name())) {
                    throw new IllegalArgumentException("The job contract contains duplicate parameter names.");
                }
            }
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Parameter(String name, String type, Boolean required, JsonNode defaultValue, List<String> choices,
                            String description, boolean sensitive) {
        public Parameter {
            if (name == null || name.isBlank() || type == null || type.isBlank()) {
                throw new IllegalArgumentException("Parameter name and type are required.");
            }
            String normalizedType = type.toLowerCase(Locale.ROOT);
            sensitive = sensitive || normalizedType.contains("password") || normalizedType.contains("credential")
                    || normalizedType.contains("secret") || normalizedType.contains("token");
            if (sensitive) {
                defaultValue = null;
                choices = null;
                description = null;
            } else {
                defaultValue = defaultValue == null ? null : defaultValue.deepCopy();
                choices = choices == null ? null : List.copyOf(choices);
            }
        }

        @Override public JsonNode defaultValue() {
            return defaultValue == null ? null : defaultValue.deepCopy();
        }
    }
}
