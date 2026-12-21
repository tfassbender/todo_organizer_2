package net.tfassbender.todo.auth;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.restassured.http.ContentType;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.is;

@QuarkusTest
@TestProfile(RegistrationDisabledProfile.class)
class RegistrationDisabledTest {

  @Test
  void onlyTheAdminEmailCanRegister() {
    // open, because the admin has no account yet
    given().get("/auth/status").then().body("registrationOpen", is(true));

    given().contentType(ContentType.JSON) //
            .body(Map.of("email", "someone@example.com", "displayName", "Someone", "password", "some password")) //
            .post("/auth/register").then().statusCode(403);

    given().contentType(ContentType.JSON) //
            .body(Map.of("email", "admin@example.com", "displayName", "Admin", "password", "admin password")) //
            .post("/auth/register").then().statusCode(202);

    given().get("/auth/status").then().body("registrationOpen", is(false));
    given().contentType(ContentType.JSON) //
            .body(Map.of("email", "someone@example.com", "displayName", "Someone", "password", "some password")) //
            .post("/auth/register").then().statusCode(403);
  }
}
