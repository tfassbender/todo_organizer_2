package net.tfassbender.todo.exception;

/**
 * Thrown when a filename from a request is not a plain name inside the todos directory.
 */
public class InvalidFilenameException extends RuntimeException {

  public InvalidFilenameException(String message) {
    super(message);
  }
}
