package net.tfassbender.todo.auth;

import io.quarkus.mailer.Mail;
import io.quarkus.mailer.MockMailbox;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
@TestProfile(UsersModeProfile.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class UsersModeTest {

  private static final String SESSION_COOKIE = "todo_session";
  private static final String ADMIN_EMAIL = "admin@example.com";
  private static final String PASSWORD = "correct horse battery";
  private static final Pattern TOKEN_IN_LINK = Pattern.compile("token=([A-Za-z0-9_-]+)");

  @Inject
  MockMailbox mailbox;

  @Inject
  RateLimiter rateLimiter;

  @BeforeEach
  void resetLimits() {
    rateLimiter.reset();
    mailbox.clear();
  }

  // --- helpers ---

  private static Response register(String email, String password) {
    return given().contentType(ContentType.JSON) //
            .body(Map.of("email", email, "displayName", "Name of " + email, "password", password)) //
            .post("/auth/register");
  }

  private static Response login(String email, String password) {
    return given().contentType(ContentType.JSON).body(Map.of("email", email, "password", password)).post("/auth/login");
  }

  private String tokenFromLastMail(String email) {
    List<Mail> mails = mailbox.getMailsSentTo(email);
    assertFalse(mails.isEmpty(), "no mail sent to " + email);
    Matcher matcher = TOKEN_IN_LINK.matcher(mails.get(mails.size() - 1).getText());
    assertTrue(matcher.find(), "no link in the mail");
    return matcher.group(1);
  }

  private static void verify(String token) {
    given().contentType(ContentType.JSON).body(Map.of("token", token)).post("/auth/verify").then().statusCode(200);
  }

  /**
   * Registers, verifies and logs in a new account.
   *
   * @return the session cookie value
   */
  private String newVerifiedUser(String email) {
    register(email, PASSWORD).then().statusCode(202);
    verify(tokenFromLastMail(email));
    return login(email, PASSWORD).then().statusCode(200).extract().cookie(SESSION_COOKIE);
  }

  /**
   * @return the path of the todos in the user's personal workspace
   */
  private static String personalTodos(String sessionCookie) {
    String id = as(sessionCookie).get("/api/v1/workspaces").then().statusCode(200).extract().path("find { it.personal }.id");
    return "/api/v1/workspaces/" + id + "/todos";
  }

  private static RequestSpecification as(String sessionCookie) {
    return given().cookie(SESSION_COOKIE, sessionCookie);
  }

  // --- admin account ---

  @Test
  @Order(1)
  void aUserWhoRegistersFirstIsNotAdminAndGetsNoExistingFiles() {
    String session = newVerifiedUser("early-bird@example.com");

    as(session).get("/auth/status").then().body("user.role", is("user"));
    as(session).get(personalTodos(session)).then().statusCode(200).body("filename", empty());
  }

  @Test
  @Order(2)
  void theConfiguredEmailIsAdminAndTakesOverExistingFiles() {
    // the configured address is "Admin@Example.com" - emails are compared case-insensitively
    String session = newVerifiedUser(ADMIN_EMAIL);

    as(session).get("/auth/status").then() //
            .statusCode(200) //
            .body("authMode", is("users")) //
            .body("user.email", is(ADMIN_EMAIL)) //
            .body("user.role", is("admin")) //
            .body("user.passwordHash", nullValue());

    // the file and the opened-files setting of the single-user installation are still there
    String todos = personalTodos(session);
    assertEquals(todos, "/api/v1/workspaces/default/todos");
    as(session).get(todos).then().statusCode(200) //
            .body("filename", contains("legacy")) //
            .body("[0].hidden", is(false));
    as(session).get(todos + "/legacy").then().statusCode(200).body("content", containsString("single-user installation"));
  }

  // --- public and protected endpoints ---

  @Test
  void statusIsPublic() {
    given().get("/auth/status").then() //
            .statusCode(200) //
            .body("authMode", is("users")) //
            .body("registrationOpen", is(true)) //
            .body("user", nullValue());
  }

  @Test
  void todosNeedALogin() {
    given().get("/api/v1/workspaces").then().statusCode(401).body("errorMessage", is("Not logged in"));
    given().get("/api/v1/workspaces/default/todos").then().statusCode(401);
    given().get("/api/v1/settings").then().statusCode(401);
    given().cookie(SESSION_COOKIE, "made-up-token").get("/api/v1/workspaces").then().statusCode(401);
    given().get("/api/v1/version").then().statusCode(200);
    given().get("/api/v1/line-types").then().statusCode(200);
    given().get("/api/v1/openapi").then().statusCode(200);
  }

  // --- registration and verification ---

  @Test
  void loginNeedsAVerifiedEmail() {
    register("unverified@example.com", PASSWORD).then().statusCode(202);

    login("unverified@example.com", PASSWORD).then().statusCode(403).body("errorMessage", containsString("confirm"));
  }

  @Test
  void verificationMailLinksToThePublicUrl() {
    register("link@example.com", PASSWORD).then().statusCode(202);

    String text = mailbox.getMailsSentTo("link@example.com").get(0).getText();
    assertTrue(text.contains("https://todo.example.com/verify.html?token="), text);
  }

  @Test
  void verificationTokenWorksOnlyOnce() {
    register("once@example.com", PASSWORD).then().statusCode(202);
    String token = tokenFromLastMail("once@example.com");

    verify(token);
    given().contentType(ContentType.JSON).body(Map.of("token", token)).post("/auth/verify").then().statusCode(400);
  }

  @Test
  void registeringAnExistingEmailLooksTheSame() {
    newVerifiedUser("taken@example.com");
    mailbox.clear();

    String message = register("TAKEN@example.com", "another password").then().statusCode(202).extract().path("message");
    String messageNew = register("fresh@example.com", PASSWORD).then().statusCode(202).extract().path("message");
    assertEquals(messageNew, message);

    // the owner of the address is told instead
    assertTrue(mailbox.getMailsSentTo("taken@example.com").get(0).getText().contains("already have one"));
  }

  @Test
  void invalidRegistrationsAreRejected() {
    register("not-an-email", PASSWORD).then().statusCode(400);
    register("short@example.com", "short").then().statusCode(400).body("errorMessage", containsString("at least 8"));
  }

  // --- login ---

  @Test
  void wrongPasswordAndUnknownEmailGetTheSameAnswer() {
    newVerifiedUser("login@example.com");

    String wrongPassword = login("login@example.com", "wrong password").then().statusCode(401).extract().path("errorMessage");
    String unknownEmail = login("nobody@example.com", "wrong password").then().statusCode(401).extract().path("errorMessage");
    assertEquals(wrongPassword, unknownEmail);
  }

  @Test
  void sessionCookieIsHttpOnlyStrictAndSecure() {
    register("cookie@example.com", PASSWORD).then().statusCode(202);
    verify(tokenFromLastMail("cookie@example.com"));

    String setCookie = login("cookie@example.com", PASSWORD).then().statusCode(200).extract().header("Set-Cookie");
    assertTrue(setCookie.contains("HttpOnly"), setCookie);
    assertTrue(setCookie.contains("SameSite=Strict"), setCookie);
    assertTrue(setCookie.contains("Secure"), setCookie);
  }

  @Test
  void loginIsRateLimited() {
    newVerifiedUser("limited@example.com");

    for (int i = 0; i < 10; i++) {
      login("limited@example.com", "wrong password").then().statusCode(401);
    }
    login("limited@example.com", PASSWORD).then().statusCode(429);
  }

  @Test
  void bearerTokenWorksForApps() {
    newVerifiedUser("app@example.com");

    String token = given().contentType(ContentType.JSON) //
            .body(Map.of("email", "app@example.com", "password", PASSWORD, "deviceLabel", "Pixel")) //
            .post("/auth/token").then() //
            .statusCode(200) //
            .header("Set-Cookie", nullValue()) //
            .body("user.email", is("app@example.com")) //
            .extract().path("token");

    given().header("Authorization", "Bearer " + token).get("/api/v1/workspaces").then().statusCode(200);
  }

  @Test
  void logoutEndsTheSession() {
    String session = newVerifiedUser("logout@example.com");

    as(session).post("/auth/logout").then().statusCode(200);
    as(session).get("/api/v1/workspaces").then().statusCode(401);
  }

  @Test
  void logoutAllEndsEverySession() {
    String first = newVerifiedUser("devices@example.com");
    String second = login("devices@example.com", PASSWORD).then().statusCode(200).extract().cookie(SESSION_COOKIE);

    as(first).post("/auth/logout-all").then().statusCode(200);
    as(first).get("/api/v1/workspaces").then().statusCode(401);
    as(second).get("/api/v1/workspaces").then().statusCode(401);
  }

  // --- per-user data ---

  @Test
  void usersOnlySeeTheirOwnFiles() {
    String alice = newVerifiedUser("alice@example.com");
    String bob = newVerifiedUser("bob@example.com");

    String aliceTodos = personalTodos(alice);
    String bobTodos = personalTodos(bob);
    as(alice).post(aliceTodos + "/alice-plans").then().statusCode(201);

    as(alice).get(aliceTodos).then().body("filename", hasItem("alice-plans"));
    as(bob).get(bobTodos).then().statusCode(200).body("filename", not(hasItem("alice-plans")));
    as(bob).get(bobTodos).then().body("filename", not(hasItem("legacy")));
    // alice's workspace doesn't exist for bob
    as(bob).get(aliceTodos + "/alice-plans").then().statusCode(404);
    as(bob).get(aliceTodos).then().statusCode(404);

    // bob can use the same name without touching alice's file
    as(bob).post(bobTodos + "/alice-plans").then().statusCode(201);
    as(bob).contentType(ContentType.TEXT).body("bob's version").put(bobTodos + "/alice-plans").then().statusCode(200);
    as(alice).get(aliceTodos + "/alice-plans").then().body("content", startsWith("# alice-plans"));
  }

  // --- password reset and change ---

  @Test
  void passwordResetEndsSessionsAndWorksOnce() {
    String session = newVerifiedUser("reset@example.com");
    mailbox.clear();

    given().contentType(ContentType.JSON).body(Map.of("email", "reset@example.com")).post("/auth/forgot-password").then().statusCode(202);
    String token = tokenFromLastMail("reset@example.com");

    Map<String, String> reset = Map.of("token", token, "password", "a new password");
    given().contentType(ContentType.JSON).body(reset).post("/auth/reset-password").then().statusCode(200);
    given().contentType(ContentType.JSON).body(reset).post("/auth/reset-password").then().statusCode(400);

    as(session).get("/api/v1/workspaces").then().statusCode(401);
    login("reset@example.com", PASSWORD).then().statusCode(401);
    login("reset@example.com", "a new password").then().statusCode(200);
  }

  @Test
  void forgotPasswordForUnknownEmailLooksTheSame() {
    String known = given().contentType(ContentType.JSON).body(Map.of("email", ADMIN_EMAIL)).post("/auth/forgot-password") //
            .then().statusCode(202).extract().path("message");
    String unknown = given().contentType(ContentType.JSON).body(Map.of("email", "unknown@example.com")).post("/auth/forgot-password") //
            .then().statusCode(202).extract().path("message");

    assertEquals(known, unknown);
    assertTrue(mailbox.getMailsSentTo("unknown@example.com").isEmpty());
  }

  @Test
  void changePasswordNeedsTheCurrentOneAndEndsSessions() {
    String session = newVerifiedUser("change@example.com");

    as(session).contentType(ContentType.JSON).body(Map.of("currentPassword", "wrong password", "newPassword", "a new password")) //
            .post("/auth/change-password").then().statusCode(403);
    as(session).contentType(ContentType.JSON).body(Map.of("currentPassword", PASSWORD, "newPassword", "a new password")) //
            .post("/auth/change-password").then().statusCode(200);

    as(session).get("/api/v1/workspaces").then().statusCode(401);
    login("change@example.com", "a new password").then().statusCode(200);
  }

  @Test
  void changeNameKeepsTheSession() {
    String session = newVerifiedUser("name@example.com");

    as(session).contentType(ContentType.JSON).body(Map.of("displayName", "  New Name ")) //
            .post("/auth/change-name").then().statusCode(200).body("displayName", is("New Name"));
    as(session).get("/auth/status").then().body("user.displayName", is("New Name"));
    as(session).get("/api/v1/workspaces").then().statusCode(200).body("[0].members[0].displayName", is("New Name"));

    as(session).contentType(ContentType.JSON).body(Map.of("displayName", " ")).post("/auth/change-name").then().statusCode(400);
    as(session).contentType(ContentType.JSON).body(Map.of("displayName", "x".repeat(101))).post("/auth/change-name").then().statusCode(400);
    given().contentType(ContentType.JSON).body(Map.of("displayName", "Nobody")).post("/auth/change-name").then().statusCode(401);
  }

  // --- account deletion ---

  @Test
  void deletingAnAccountDeletesItsWorkspace() {
    String session = newVerifiedUser("delete@example.com");
    as(session).post(personalTodos(session) + "/to-be-deleted").then().statusCode(201);

    String userId = as(session).get("/auth/status").then().extract().path("user.id");
    long workspacesBefore = countWorkspaceDirs();

    as(session).contentType(ContentType.JSON).body(Map.of("password", "wrong password")).post("/auth/delete-account").then().statusCode(403);
    as(session).contentType(ContentType.JSON).body(Map.of("password", PASSWORD)).post("/auth/delete-account").then().statusCode(200);

    assertEquals(workspacesBefore - 1, countWorkspaceDirs());
    assertFalse(Files.exists(UsersModeProfile.TODOS_DIR.resolve("users").resolve(userId)));
    as(session).get("/api/v1/workspaces").then().statusCode(401);
    login("delete@example.com", PASSWORD).then().statusCode(401);
  }

  @Test
  void otherAccountsAreNoAdmins() {
    String session = newVerifiedUser("not-admin@example.com");
    as(session).get("/auth/status").then().body("user.role", is("user"));
  }

  @Test
  void theAdminCantBeDeletedWhileOthersExist() {
    newVerifiedUser("someone-else@example.com");
    String admin = login(ADMIN_EMAIL, PASSWORD).then().statusCode(200).extract().cookie(SESSION_COOKIE);

    as(admin).contentType(ContentType.JSON).body(Map.of("password", PASSWORD)).post("/auth/delete-account").then().statusCode(409);
  }

  private static long countWorkspaceDirs() {
    try (var dirs = Files.list(UsersModeProfile.TODOS_DIR.resolve("workspaces"))) {
      return dirs.count();
    }
    catch (java.io.IOException e) {
      throw new java.io.UncheckedIOException(e);
    }
  }
}
