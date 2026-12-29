package dev.alexey.devassist.knowledge.exception;

public class DocumentConflictException extends RuntimeException {
    public DocumentConflictException(Throwable cause) {
        super("Concurrent document change", cause);
    }
}
