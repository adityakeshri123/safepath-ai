package ai.safepath.roadintelligence.exception;

/**
 * Thrown when a requested resource does not exist. Mapped to HTTP {@code 404} by
 * {@link GlobalExceptionHandler}.
 */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}
