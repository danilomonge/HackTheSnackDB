package de.pecus.api.exception;

/** The client sent parameters the API cannot accept; answered with 400. */
public class InvalidRequestException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public InvalidRequestException(String message) {
        super(message);
    }
}
