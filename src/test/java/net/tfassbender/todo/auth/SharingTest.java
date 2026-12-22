package net.tfassbender.todo.auth;

import io.quarkus.mailer.MockMailbox;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Workspaces shared between accounts: members, roles, visibility, copy and move.
 */
@QuarkusTest
@TestProfile(SharingProfile.class)
class SharingTest {

  private static final String SESSION_COOKIE = "todo_session";
  private static final String PASSWORD = "correct horse battery";
  private static final Pattern TOKEN_IN_LINK = Pattern.compile("token=([A-Za-z0-9_-]+)");

  @Inject
  MockMailbox mailbox;

  @Inject
  RateLimiter rateLimiter;

  @BeforeEach
  void resetLimits() {
    rateLimiter.reset();
  }

  /**
   * A logged-in account.
   */
  private record User(String email, String session, String id, String personalWorkspace) {

    RequestSpecification req() {
      return given().cookie(SESSION_COOKIE, session);
    }

    RequestSpecification json(Object body) {
      return req().contentType(ContentType.JSON).body(body);
    }
  }

  private User newUser(String name) {
    String email = name.toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    given().contentType(ContentType.JSON) //
            .body(Map.of("email", email, "displayName", name, "password", PASSWORD)) //
            .post("/auth/register").then().statusCode(202);

    Matcher matcher = TOKEN_IN_LINK.matcher(mailbox.getMailsSentTo(email).get(0).getText());
    assertTrue(matcher.find());
    given().contentType(ContentType.JSON).body(Map.of("token", matcher.group(1))).post("/auth/verify").then().statusCode(200);

    String session = given().contentType(ContentType.JSON).body(Map.of("email", email, "password", PASSWORD)) //
            .post("/auth/login").then().statusCode(200).extract().cookie(SESSION_COOKIE);
    String id = given().cookie(SESSION_COOKIE, session).get("/auth/status").then().extract().path("user.id");
    String personal = given().cookie(SESSION_COOKIE, session).get("/api/v1/workspaces").then().extract().path("find { it.personal }.id");
    return new User(email, session, id, personal);
  }

  private static String createWorkspace(User owner, String name) {
    return owner.json(Map.of("name", name)).post("/api/v1/workspaces").then() //
            .statusCode(201) //
            .body("role", is("owner")) //
            .body("personal", is(false)) //
            .extract().path("id");
  }

  private static Response addMember(User owner, String workspaceId, User member, String role) {
    return owner.json(Map.of("email", member.email(), "role", role)).post("/api/v1/workspaces/" + workspaceId + "/members");
  }

  private static String todos(String workspaceId) {
    return "/api/v1/workspaces/" + workspaceId + "/todos";
  }

  private static Response createFile(User user, String workspaceId, String filename) {
    return user.req().post(todos(workspaceId) + "/" + filename);
  }

  private static Response transfer(User user, String workspaceId, String filename, String action, String targetWorkspace, String targetFilename) {
    return user.json(Map.of("targetWorkspace", targetWorkspace, "targetFilename", targetFilename)) //
            .post(todos(workspaceId) + "/" + filename + "/" + action);
  }

  private static Response setHidden(User user, String workspaceId, String filename, boolean hidden) {
    Map<String, Object> body = new HashMap<>();
    body.put("workspaceId", workspaceId);
    body.put("filename", filename);
    body.put("hidden", hidden);
    return user.json(body).put("/api/v1/settings/hidden");
  }

  // --- members ---

  @Test
  void addedMembersSeeTheWorkspaceAndItsFiles() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    String ws = createWorkspace(alice, "Household");
    createFile(alice, ws, "shopping").then().statusCode(201);

    addMember(alice, ws, bob, "editor").then() //
            .statusCode(201) //
            .body("members.displayName", contains("Alice", "Bob")) //
            .body("members.role", contains("owner", "editor"));

    bob.req().get("/api/v1/workspaces").then() //
            .body("find { it.id == '" + ws + "' }.name", is("Household")) //
            .body("find { it.id == '" + ws + "' }.role", is("editor"));
    bob.req().get(todos(ws)).then().statusCode(200).body("filename", contains("shopping"));
  }

  @Test
  void membersAreFoundByExactEmailOnly() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    String ws = createWorkspace(alice, "Exact");

    alice.json(Map.of("email", "nobody@example.com", "role", "viewer")).post("/api/v1/workspaces/" + ws + "/members").then().statusCode(404);
    String partial = bob.email().substring(0, bob.email().indexOf('@'));
    alice.json(Map.of("email", partial, "role", "viewer")).post("/api/v1/workspaces/" + ws + "/members").then().statusCode(404);
    // the email is compared case-insensitively
    alice.json(Map.of("email", bob.email().toUpperCase(), "role", "viewer")).post("/api/v1/workspaces/" + ws + "/members").then().statusCode(201);
    addMember(alice, ws, bob, "editor").then().statusCode(409);
    alice.json(Map.of("email", bob.email(), "role", "admin")).post("/api/v1/workspaces/" + ws + "/members").then().statusCode(400);
  }

  @Test
  void thePersonalWorkspaceCantBeShared() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    addMember(alice, alice.personalWorkspace(), bob, "viewer").then().statusCode(400);
    alice.req().delete("/api/v1/workspaces/" + alice.personalWorkspace()).then().statusCode(400);
  }

  @Test
  void nonMembersGetNotFound() {
    User alice = newUser("Alice");
    User eve = newUser("Eve");
    String ws = createWorkspace(alice, "Private");
    createFile(alice, ws, "secret").then().statusCode(201);

    eve.req().get("/api/v1/workspaces/" + ws).then().statusCode(404);
    eve.req().get(todos(ws) + "/secret").then().statusCode(404);
    eve.req().contentType(ContentType.TEXT).body("hacked").put(todos(ws) + "/secret").then().statusCode(404);
    addMember(eve, ws, eve, "owner").then().statusCode(404);
  }

  // --- roles ---

  @Test
  void viewersCanReadButNotChange() {
    User alice = newUser("Alice");
    User victor = newUser("Victor");
    String ws = createWorkspace(alice, "Read only");
    createFile(alice, ws, "plan").then().statusCode(201);
    addMember(alice, ws, victor, "viewer").then().statusCode(201);

    victor.req().get(todos(ws) + "/plan").then().statusCode(200);
    victor.req().contentType(ContentType.TEXT).body("changed").put(todos(ws) + "/plan").then().statusCode(403);
    createFile(victor, ws, "new").then().statusCode(403);
    victor.req().delete(todos(ws) + "/plan").then().statusCode(403);
    transfer(victor, ws, "plan", "move", ws, "renamed").then().statusCode(403);

    // hiding only changes the viewer's own view
    setHidden(victor, ws, "plan", true).then().statusCode(200);
    victor.req().get(todos(ws)).then().body("[0].hidden", is(true));
    alice.req().get(todos(ws)).then().body("[0].hidden", is(false));

    // copying into a workspace where the viewer is editor works
    transfer(victor, ws, "plan", "copy", victor.personalWorkspace(), "my plan").then().statusCode(201);
    victor.req().get(todos(victor.personalWorkspace()) + "/my plan").then().statusCode(200);
  }

  @Test
  void onlyOwnersManageMembers() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    User carol = newUser("Carol");
    String ws = createWorkspace(alice, "Managed");
    addMember(alice, ws, bob, "editor").then().statusCode(201);

    addMember(bob, ws, carol, "viewer").then().statusCode(403);
    bob.json(Map.of("name", "Renamed")).put("/api/v1/workspaces/" + ws).then().statusCode(403);
    bob.req().delete("/api/v1/workspaces/" + ws).then().statusCode(403);

    alice.json(Map.of("role", "viewer")).put("/api/v1/workspaces/" + ws + "/members/" + bob.id()).then() //
            .statusCode(200) //
            .body("members.find { it.displayName == 'Bob' }.role", is("viewer"));
  }

  @Test
  void aWorkspaceAlwaysKeepsAnOwner() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    String ws = createWorkspace(alice, "Owned");
    addMember(alice, ws, bob, "editor").then().statusCode(201);

    alice.req().delete("/api/v1/workspaces/" + ws + "/members/" + alice.id()).then().statusCode(409);
    alice.json(Map.of("role", "editor")).put("/api/v1/workspaces/" + ws + "/members/" + alice.id()).then().statusCode(409);

    // with a second owner, the first can leave
    alice.json(Map.of("role", "owner")).put("/api/v1/workspaces/" + ws + "/members/" + bob.id()).then().statusCode(200);
    alice.req().delete("/api/v1/workspaces/" + ws + "/members/" + alice.id()).then().statusCode(204);
    alice.req().get(todos(ws)).then().statusCode(404);
  }

  @Test
  void removedMembersAndLeaversLoseAccess() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    User carol = newUser("Carol");
    String ws = createWorkspace(alice, "Temporary");
    addMember(alice, ws, bob, "editor").then().statusCode(201);
    addMember(alice, ws, carol, "viewer").then().statusCode(201);

    alice.req().delete("/api/v1/workspaces/" + ws + "/members/" + bob.id()).then().statusCode(204);
    bob.req().get(todos(ws)).then().statusCode(404);

    carol.req().delete("/api/v1/workspaces/" + ws + "/members/" + carol.id()).then().statusCode(204);
    carol.req().get("/api/v1/workspaces").then().body("id", not(hasItem(ws)));
  }

  @Test
  void deletingAWorkspaceRemovesItForEveryone() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    String ws = createWorkspace(alice, "Short-lived");
    createFile(alice, ws, "gone").then().statusCode(201);
    addMember(alice, ws, bob, "editor").then().statusCode(201);

    alice.req().delete("/api/v1/workspaces/" + ws).then().statusCode(204);
    bob.req().get(todos(ws)).then().statusCode(404);
    bob.req().get("/api/v1/workspaces").then().body("id", not(hasItem(ws)));
  }

  @Test
  void deletingTheOnlyOwnersAccountDeletesTheirSharedWorkspaces() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    String ws = createWorkspace(alice, "Alice's");
    addMember(alice, ws, bob, "editor").then().statusCode(201);

    alice.json(Map.of("password", PASSWORD)).post("/auth/delete-account").then().statusCode(200);
    bob.req().get(todos(ws)).then().statusCode(404);
  }

  // --- files across workspaces ---

  @Test
  void movingAFileIntoASharedWorkspaceSharesIt() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    String ws = createWorkspace(alice, "Project");
    addMember(alice, ws, bob, "viewer").then().statusCode(201);
    createFile(alice, alice.personalWorkspace(), "notes").then().statusCode(201);

    transfer(alice, alice.personalWorkspace(), "notes", "move", ws, "notes").then().statusCode(200);

    alice.req().get(todos(alice.personalWorkspace()) + "/notes").then().statusCode(404);
    bob.req().get(todos(ws) + "/notes").then().statusCode(200).body("hidden", is(false));
  }

  @Test
  void movingIntoAWorkspaceWithoutEditorRightsIsForbidden() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    String ws = createWorkspace(alice, "Look only");
    addMember(alice, ws, bob, "viewer").then().statusCode(201);
    createFile(bob, bob.personalWorkspace(), "mine").then().statusCode(201);

    transfer(bob, bob.personalWorkspace(), "mine", "move", ws, "mine").then().statusCode(403);
    transfer(bob, bob.personalWorkspace(), "mine", "copy", ws, "mine").then().statusCode(403);
  }

  @Test
  void renamingKeepsEveryMembersHiddenFlag() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    String ws = createWorkspace(alice, "Renames");
    createFile(alice, ws, "old name").then().statusCode(201);
    addMember(alice, ws, bob, "editor").then().statusCode(201);
    setHidden(bob, ws, "old name", true).then().statusCode(200);

    transfer(alice, ws, "old name", "move", ws, "new name").then().statusCode(200);

    bob.req().get(todos(ws) + "/new name").then().statusCode(200).body("hidden", is(true));
    alice.req().get(todos(ws) + "/new name").then().body("hidden", is(false));
  }

  @Test
  void savingAFileThatWasMovedAwayIsNotFound() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    String ws = createWorkspace(alice, "Moving");
    createFile(alice, ws, "draft").then().statusCode(201);
    addMember(alice, ws, bob, "editor").then().statusCode(201);

    transfer(alice, ws, "draft", "move", alice.personalWorkspace(), "draft").then().statusCode(200);

    bob.req().contentType(ContentType.TEXT).body("bob's edit").put(todos(ws) + "/draft").then() //
            .statusCode(404) //
            .body("errorMessage", containsString("moved or deleted"));
  }

  @Test
  void concurrentEditsOfTwoMembersConflict() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    String ws = createWorkspace(alice, "Together");
    String version = createFile(alice, ws, "list").then().statusCode(201).extract().path("version");
    addMember(alice, ws, bob, "editor").then().statusCode(201);

    alice.req().contentType(ContentType.TEXT).header("If-Match", "\"" + version + "\"").body("alice").put(todos(ws) + "/list").then().statusCode(200);
    bob.req().contentType(ContentType.TEXT).header("If-Match", "\"" + version + "\"").body("bob").put(todos(ws) + "/list").then().statusCode(409);
  }

  // --- visibility of workspaces ---

  @Test
  void membersCanHideASharedWorkspace() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    String ws = createWorkspace(alice, "Hideable");
    addMember(alice, ws, bob, "viewer").then().statusCode(201);

    Map<String, Object> body = new HashMap<>();
    body.put("workspaceId", ws);
    body.put("hidden", true);
    bob.json(body).put("/api/v1/settings/hidden").then().statusCode(200).body("hiddenWorkspaces", contains(ws));

    bob.req().get("/api/v1/workspaces").then().body("find { it.id == '" + ws + "' }.hidden", is(true));
    alice.req().get("/api/v1/workspaces").then().body("find { it.id == '" + ws + "' }.hidden", is(false));
  }

  @Test
  void workspacesAreListedPersonalFirstThenByName() {
    User alice = newUser("Alice");
    createWorkspace(alice, "Zeta");
    createWorkspace(alice, "alpha");

    List<String> names = alice.req().get("/api/v1/workspaces").then().extract().jsonPath().getList("name");
    assertEquals(List.of("Personal", "alpha", "Zeta"), names);
  }

  // --- history and trash ---

  private static Response put(User user, String workspaceId, String filename, String content) {
    return user.req().contentType(ContentType.TEXT).body(content).put(todos(workspaceId) + "/" + filename);
  }

  @Test
  void aVersionIsKeptWhenAnotherMemberGoesOn() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    User victor = newUser("Victor");
    String ws = createWorkspace(alice, "History");
    createFile(alice, ws, "list").then().statusCode(201);
    addMember(alice, ws, bob, "editor").then().statusCode(201);
    addMember(alice, ws, victor, "viewer").then().statusCode(201);

    put(alice, ws, "list", "by alice").then().statusCode(200);
    put(bob, ws, "list", "by bob").then().statusCode(200);
    put(alice, ws, "list", "by alice again").then().statusCode(200);

    String history = todos(ws) + "/list/history";
    victor.req().get(history).then().statusCode(200).body("author", contains("Bob", "Alice"));
    String id = victor.req().get(history).then().extract().path("[1].id");
    victor.req().get(history + "/" + id).then().statusCode(200).body("content", is("by alice")).body("author", is("Alice"));

    victor.req().post(history + "/" + id + "/restore").then().statusCode(403);
    bob.req().post(history + "/" + id + "/restore").then().statusCode(200).body("content", is("by alice"));

    User mallory = newUser("Mallory");
    mallory.req().get(history).then().statusCode(404);
    mallory.req().get(history + "/" + id).then().statusCode(404);
    mallory.req().post(history + "/" + id + "/restore").then().statusCode(404);
  }

  @Test
  void onlyMembersSeeTheTrashAndOnlyEditorsRestore() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    User victor = newUser("Victor");
    User mallory = newUser("Mallory");
    String ws = createWorkspace(alice, "Trash");
    addMember(alice, ws, bob, "editor").then().statusCode(201);
    addMember(alice, ws, victor, "viewer").then().statusCode(201);
    createFile(alice, ws, "plan").then().statusCode(201);
    setHidden(victor, ws, "plan", true).then().statusCode(200);

    String id = bob.req().delete(todos(ws) + "/plan").then().statusCode(200).extract().path("id");
    String trash = "/api/v1/workspaces/" + ws + "/trash";
    victor.req().get(trash).then().statusCode(200).body("files.filename", contains("plan")).body("files.deletedBy", contains("Bob"));
    victor.req().get(trash + "/" + id).then().statusCode(200).body("content", startsWith("# plan"));
    victor.req().post(trash + "/" + id + "/restore").then().statusCode(403);
    mallory.req().get(trash).then().statusCode(404);
    mallory.req().get(trash + "/" + id).then().statusCode(404);
    mallory.req().post(trash + "/" + id + "/restore").then().statusCode(404);
    // the id is only valid in its own workspace
    alice.req().get("/api/v1/workspaces/" + alice.personalWorkspace() + "/trash/" + id).then().statusCode(404);

    alice.req().post(trash + "/" + id + "/restore").then().statusCode(200);
    alice.req().get(todos(ws)).then().body("find { it.filename == 'plan' }.hidden", is(false));
    // everybody finds it as it was
    victor.req().get(todos(ws)).then().body("find { it.filename == 'plan' }.hidden", is(true));
  }

  @Test
  void theHistoryMovesToAnotherWorkspace() {
    User alice = newUser("Alice");
    User bob = newUser("Bob");
    String from = createWorkspace(alice, "From");
    String to = createWorkspace(alice, "To");
    addMember(alice, from, bob, "editor").then().statusCode(201);
    createFile(alice, from, "file").then().statusCode(201);
    put(bob, from, "file", "by bob").then().statusCode(200);

    transfer(alice, from, "file", "move", to, "moved").then().statusCode(200);
    alice.req().get(todos(to) + "/moved/history").then().statusCode(200).body("author", contains("Alice"));
  }
}
