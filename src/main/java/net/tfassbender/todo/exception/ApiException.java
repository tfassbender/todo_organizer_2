package net.tfassbender.todo.exception;

import jakarta.ws.rs.core.Response;

/**
 * An error with an HTTP status, turned into an ErrorResponseDto by ApiExceptionMapper.
 */
public class ApiException extends RuntimeException {

  public final Response.StatusType status;

  public ApiException(Response.StatusType status, String message) {
    super(message);
    this.status = status;
  }

  public static ApiException tooManyRequests() {
    return new ApiException(Response.Status.TOO_MANY_REQUESTS, "Too many attempts - please wait a few minutes");
  }
}
