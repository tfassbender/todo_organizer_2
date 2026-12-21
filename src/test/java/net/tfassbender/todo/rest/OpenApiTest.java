package net.tfassbender.todo.rest;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

/**
 * The OpenAPI description is the contract for the Android app.
 */
@QuarkusTest
@TestProfile(TempTodosDirProfile.class)
class OpenApiTest {

  @Test
  void theApiIsDescribed() {
    given().accept("application/json").get("/api/v1/openapi").then() //
            .statusCode(200) //
            .body("info.title", is("TODO Organizer API")) //
            .body("paths", hasKey("/api/v1/workspaces/{ws}/todos/{filename}")) //
            .body("paths", hasKey("/api/v1/workspaces/{ws}/members")) //
            .body("paths", hasKey("/api/v1/settings/hidden")) //
            .body("paths", hasKey("/api/v1/line-types")) //
            .body("paths", hasKey("/auth/token")) //
            .body("components.securitySchemes", hasKey("bearer")) //
            .body("components.schemas", hasKey("TodoFileDto"));
  }

  @Test
  void protectedEndpointsDeclareTheirSecurity() {
    given().accept("application/json").get("/api/v1/openapi").then() //
            .body("paths.'/api/v1/workspaces'.get.security", notNullValue()) //
            .body("paths.'/api/v1/version'.get.security", nullValue());
  }
}
