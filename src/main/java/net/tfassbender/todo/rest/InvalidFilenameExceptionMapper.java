package net.tfassbender.todo.rest;

import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import net.tfassbender.todo.dto.ErrorResponseDto;
import net.tfassbender.todo.exception.InvalidFilenameException;

@Provider
public class InvalidFilenameExceptionMapper implements ExceptionMapper<InvalidFilenameException> {

  @Override
  public Response toResponse(InvalidFilenameException exception) {
    return Response.status(Response.Status.BAD_REQUEST) //
            .type(MediaType.APPLICATION_JSON) //
            .entity(new ErrorResponseDto(exception.getMessage())) //
            .build();
  }
}
