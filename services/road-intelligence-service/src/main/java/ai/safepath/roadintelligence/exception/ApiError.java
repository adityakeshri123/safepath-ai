package ai.safepath.roadintelligence.exception;

/**
 * Standard error body returned for any handled exception. Serialised with camelCase field
 * names (matching the rest of the API).
 *
 * @param timestamp ISO-8601 instant the error was produced (e.g. {@code OffsetDateTime.now()})
 * @param status    HTTP status code (e.g. {@code 400}, {@code 404}, {@code 500})
 * @param error     HTTP reason phrase (e.g. {@code "Bad Request"})
 * @param message   human-readable detail
 * @param path      the request path that produced the error
 */
public record ApiError(
        String timestamp,
        int status,
        String error,
        String message,
        String path
) {
}
