package net.tfassbender.todo.rest;

import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import net.tfassbender.todo.dto.ErrorResponseDto;
import net.tfassbender.todo.exception.ApiException;

@Provider
public class ApiExceptionMapper implements ExceptionMapper<ApiException> {

  @Override
  public Response toResponse(ApiException exception) {
    return Response.status(exception.status) //
            .type(MediaType.APPLICATION_JSON) //
            .entity(new ErrorResponseDto(exception.getMessage())) //
            .build();
  }
}
