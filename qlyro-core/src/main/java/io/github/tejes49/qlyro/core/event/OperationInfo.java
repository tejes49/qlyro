package io.github.tejes49.qlyro.core.event;

import graphql.language.OperationDefinition;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Which operation an event or report is about.
 *
 * @param type query, mutation or subscription
 * @param name the operation name, or {@code null} for an anonymous operation
 * @param clientKey the client's budget key ({@code anonymous} when none was supplied)
 */
public record OperationInfo(
        OperationDefinition.Operation type, @Nullable String name, String clientKey) {

    /**
     * Validates the record.
     *
     * @param type operation type
     * @param name operation name, nullable
     * @param clientKey client key
     */
    public OperationInfo {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(clientKey, "clientKey");
    }
}
