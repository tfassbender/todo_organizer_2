package net.tfassbender.todo.exception;

/**
 * Thrown when a todo file is saved based on a version that is no longer the current one
 * (the file was changed in the meantime, e.g. on another device).
 */
public class VersionConflictException extends Exception {

  public final String currentVersion;

  public VersionConflictException(String message, String currentVersion) {
    super(message);
    this.currentVersion = currentVersion;
  }
}
