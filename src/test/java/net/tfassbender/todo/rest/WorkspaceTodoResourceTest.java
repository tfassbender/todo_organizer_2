package net.tfassbender.todo.rest;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The todo API in auth mode "none": one workspace ("default"), no login.
 */
@QuarkusTest
@TestProfile(TempTodosDirProfile.class)
class WorkspaceTodoResourceTest {

  private static final Path TODOS_DIR = TempTodosDirProfile.TODOS_DIR;
  private static final String TODOS = "/api/v1/workspaces/default/todos";
  private static final String TRASH = "/api/v1/workspaces/default/trash";

  private static Response create(String filename) {
    return given().pathParam("name", filename).post(TODOS + "/{name}");
  }

  private static Response get(String filename) {
    return given().pathParam("name", filename).get(TODOS + "/{name}");
  }

  private static Response delete(String filename) {
    return given().pathParam("name", filename).delete(TODOS + "/{name}");
  }

  private static Response put(String filename, String content, String ifMatch) {
    var request = given().pathParam("name", filename).contentType(ContentType.TEXT).body(content);
    if (ifMatch != null) {
      request.header("If-Match", ifMatch);
    }
    return request.put(TODOS + "/{name}");
  }

  private static Response transfer(String filename, String action, String targetFilename) {
    return given().pathParam("name", filename).contentType(ContentType.JSON) //
            .body(Map.of("targetFilename", targetFilename)) //
            .post(TODOS + "/{name}/" + action);
  }

  private static void setHidden(String filename, boolean hidden) {
    var body = new java.util.HashMap<String, Object>();
    body.put("workspaceId", "default");
    body.put("filename", filename);
    body.put("hidden", hidden);
    given().contentType(ContentType.JSON).body(body).put("/api/v1/settings/hidden").then().statusCode(200);
  }

  private static List<Map<String, Object>> list() {
    return given().get(TODOS).then().statusCode(200).extract().jsonPath().getList("$");
  }

  private static Map<String, Object> listed(String filename) {
    return list().stream().filter(f -> filename.equals(f.get("filename"))).findFirst().orElse(null);
  }

  // --- workspaces in mode none ---

  @Test
  void theDefaultWorkspaceIsTheOnlyOne() {
    given().get("/api/v1/workspaces").then() //
            .statusCode(200) //
            .body("id", contains("default")) //
            .body("[0].personal", is(true)) //
            .body("[0].role", is("owner"));
  }

  @Test
  void otherWorkspacesDontExist() {
    given().get("/api/v1/workspaces/someone-else/todos").then().statusCode(404);
    given().contentType(ContentType.JSON).body(Map.of("name", "Shared")).post("/api/v1/workspaces").then().statusCode(404);
  }

  @Test
  void noLoginInAuthModeNone() {
    given().get("/auth/status").then().statusCode(200).body("authMode", is("none"));
    given().contentType(ContentType.JSON).body("{}").post("/auth/login").then().statusCode(404);
    given().contentType(ContentType.JSON).body("{}").post("/auth/register").then().statusCode(404);
  }

  @Test
  void versionIsReturned() {
    given().get("/api/v1/version").then().statusCode(200).body("version", notNullValue());
  }

  // --- migration of version 2 settings ---

  @Test
  void filesThatWereNotOpenBecomeHidden() {
    assertEquals(false, listed("legacy-open").get("hidden"));
    assertEquals(true, listed("legacy-closed").get("hidden"));
    // hidden files are listed without content
    assertNull(listed("legacy-closed").get("content"));
    assertNotNull(listed("legacy-open").get("content"));
  }

  // --- create / read ---

  @Test
  void createReturnsNewVisibleFileWithVersion() {
    create("create-test").then() //
            .statusCode(201) //
            .header("ETag", notNullValue()) //
            .body("filename", is("create-test")) //
            .body("content", startsWith("# create-test")) //
            .body("icon", is("icon_todo_small.png")) //
            .body("version", notNullValue()) //
            .body("hidden", is(false));

    assertTrue(Files.exists(TODOS_DIR.resolve("create-test.todo")));
    assertEquals(false, listed("create-test").get("hidden"));
  }

  @Test
  void createExistingFileIsConflict() {
    create("create-twice").then().statusCode(201);
    create("create-twice").then().statusCode(409).body("errorMessage", containsString("already exists"));
  }

  @Test
  void getReturnsContentAndVersion() {
    String version = create("get-test").then().statusCode(201).extract().path("version");

    get("get-test").then() //
            .statusCode(200) //
            .header("ETag", containsString(version)) //
            .body("content", startsWith("# get-test")) //
            .body("version", is(version));
  }

  @Test
  void getMissingFileIsNotFound() {
    get("does-not-exist").then().statusCode(404).body("errorMessage", notNullValue());
  }

  @Test
  void filenamesWithSpecialCharactersWork() {
    String filename = "special # name 100%";
    create(filename).then().statusCode(201);
    put(filename, "! important", null).then().statusCode(200).body("icon", is("icon_important_small.png"));

    get(filename).then().statusCode(200).body("content", is("! important"));
  }

  @Test
  void listWithoutContentDoesNotReadFiles() {
    create("list-test").then().statusCode(201);

    given().urlEncodingEnabled(false).get(TODOS + "?no-content").then() //
            .statusCode(200) //
            .body("find { it.filename == 'list-test' }", notNullValue()) //
            .body("content", everyItem(nullValue()));
  }

  // --- update ---

  @Test
  void updateRecomputesIconAndVersion() {
    String oldVersion = create("update-test").then().statusCode(201).extract().path("version");

    String newVersion = put("update-test", "? question\n/ done", "\"" + oldVersion + "\"").then() //
            .statusCode(200) //
            .body("icon", is("icon_question_small.png")) //
            .extract().path("version");

    assertNotEquals(oldVersion, newVersion);
  }

  @Test
  void updateWithStaleVersionIsConflictAndKeepsFile() throws IOException {
    String version = create("conflict-test").then().statusCode(201).extract().path("version");
    put("conflict-test", "edit from device A", "\"" + version + "\"").then().statusCode(200);

    put("conflict-test", "edit from device B", "\"" + version + "\"").then() //
            .statusCode(409) //
            .body("errorMessage", containsString("changed"));

    assertEquals("edit from device A", Files.readString(TODOS_DIR.resolve("conflict-test.todo")));
  }

  @Test
  void updateWithoutIfMatchOverwrites() {
    create("no-if-match").then().statusCode(201);
    put("no-if-match", "first", null).then().statusCode(200);
    put("no-if-match", "second", null).then().statusCode(200);

    get("no-if-match").then().body("content", is("second"));
  }

  @Test
  void updateOfMissingFileSaysMovedOrDeleted() {
    put("update-missing", "content", null).then().statusCode(404).body("errorMessage", containsString("moved or deleted"));
  }

  @Test
  void updateLeavesNoTempFiles() throws IOException {
    create("temp-test").then().statusCode(201);
    put("temp-test", "changed once", null).then().statusCode(200);
    put("temp-test", "changed twice", null).then().statusCode(200);

    try (Stream<Path> files = Files.list(TODOS_DIR)) {
      assertTrue(files.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")));
    }
  }

  // --- delete, rename, copy ---

  @Test
  void aDeletedFileCanBeRestoredWithAllItsChanges() {
    create("trash-test").then().statusCode(201);
    put("trash-test", "edited", null).then().statusCode(200);
    put("trash-test", "edited again on the same day", null).then().statusCode(200);

    String id = delete("trash-test").then().statusCode(200).body("filename", is("trash-test")).extract().path("id");
    get("trash-test").then().statusCode(404);
    delete("trash-test").then().statusCode(404);

    given().get(TRASH).then().statusCode(200).body("keepDays", is(30)) //
            .body("files.find { it.id == '" + id + "' }.filename", is("trash-test")) //
            .body("files.find { it.id == '" + id + "' }.content", nullValue());
    given().get(TRASH + "/" + id).then().statusCode(200).body("content", is("edited again on the same day"));

    given().post(TRASH + "/" + id + "/restore").then().statusCode(200).body("filename", is("trash-test"));
    get("trash-test").then().statusCode(200).body("content", is("edited again on the same day"));
    given().get(TRASH + "/" + id).then().statusCode(404);
    given().post(TRASH + "/" + id + "/restore").then().statusCode(404);
  }

  @Test
  void aRestoredFileGetsAnotherNameIfItsNameIsTaken() {
    String[] ids = new String[3];
    for (int i = 0; i < 3; i++) {
      create("trash-taken").then().statusCode(201);
      put("trash-taken", "file " + i, null).then().statusCode(200);
      ids[i] = delete("trash-taken").then().extract().path("id");
    }
    given().post(TRASH + "/" + ids[0] + "/restore").then().statusCode(200).body("filename", is("trash-taken"));
    given().post(TRASH + "/" + ids[1] + "/restore").then().statusCode(200).body("filename", is("trash-taken (restored)"));
    given().post(TRASH + "/" + ids[2] + "/restore").then().statusCode(200).body("filename", is("trash-taken (restored 2)"));
    get("trash-taken").then().body("content", is("file 0"));
    get("trash-taken (restored 2)").then().body("content", is("file 2"));
  }

  @Test
  void aRestoredFileGetsItsPlaceBack() {
    for (String name : List.of("place-a", "place-b", "place-c")) {
      create(name).then().statusCode(201);
    }
    given().contentType(ContentType.JSON).body(Map.of("workspaceId", "default", "filenames", List.of("place-c", "place-b", "place-a"))) //
            .put("/api/v1/settings/order").then().statusCode(200);

    String id = delete("place-b").then().extract().path("id");
    given().post(TRASH + "/" + id + "/restore").then().statusCode(200);

    List<Object> order = list().stream().map(f -> f.get("filename")).filter(n -> n.toString().startsWith("place-")).toList();
    assertEquals(List.of("place-c", "place-b", "place-a"), order);
  }

  @Test
  void deletedFilesAreRemovedForGoodWhenTheirTimeIsUp() throws IOException {
    create("trash-old").then().statusCode(201);
    String id = delete("trash-old").then().extract().path("id");
    Path dir = TODOS_DIR.resolve(".trash").resolve(id);
    Path info = dir.resolve("info.json");
    Files.writeString(info, Files.readString(info).replaceAll("\"deletedAt\" : \"[^\"]+\"", "\"deletedAt\" : \"" + Instant.now().minus(Duration.ofDays(31)) + "\""));

    given().get(TRASH).then().statusCode(200).body("files.id", not(hasItem(id)));
    assertFalse(Files.exists(dir));
  }

  @Test
  void trashIdsCantLeadToOtherFiles() {
    given().urlEncodingEnabled(false).get(TRASH + "/..%2F.settings").then().statusCode(greaterThanOrEqualTo(400));
    for (String id : List.of("..%2F.settings", "..%2F..%2Fworkspaces", "%2E%2E%5C.settings", "history.json")) {
      given().urlEncodingEnabled(false).get(TRASH + "/" + id).then().statusCode(404);
      given().urlEncodingEnabled(false).post(TRASH + "/" + id + "/restore").then().statusCode(404);
    }
  }

  // --- history ---

  /**
   * Pretends that the last change of the file was some time ago.
   */
  private static void lastEditWas(String filename, Duration ago) throws IOException {
    Files.setLastModifiedTime(TODOS_DIR.resolve(filename + ".todo"), FileTime.from(Instant.now().minus(ago)));
  }

  private static List<String> versionIds(String filename) {
    return given().pathParam("name", filename).get(TODOS + "/{name}/history").then().statusCode(200).extract().path("id");
  }

  private static String versionContent(String filename, String id) {
    return given().pathParam("name", filename).get(TODOS + "/{name}/history/" + id).then().statusCode(200).extract().path("content");
  }

  @Test
  void aVersionIsKeptWhenEditingGoesOnAfterAPause() throws IOException {
    create("history-test").then().statusCode(201);
    put("history-test", "one", null).then().statusCode(200);
    put("history-test", "two", null).then().statusCode(200);
    assertEquals(List.of(), versionIds("history-test"));

    lastEditWas("history-test", Duration.ofMinutes(11));
    put("history-test", "three", null).then().statusCode(200);
    put("history-test", "four", null).then().statusCode(200);
    lastEditWas("history-test", Duration.ofMinutes(11));
    put("history-test", "five", null).then().statusCode(200);

    List<String> ids = versionIds("history-test");
    assertEquals(List.of("four", "two"), ids.stream().map(id -> versionContent("history-test", id)).toList());
    given().get(TODOS + "/history-test/history/12345").then().statusCode(404);
    given().get(TODOS + "/history-missing/history").then().statusCode(404);
  }

  @Test
  void aFileWithoutHistoryKeepsItsOldContent() throws IOException {
    // from before there was a history, or put there by hand
    Files.writeString(TODOS_DIR.resolve("history-legacy.todo"), "old content");
    put("history-legacy", "new content", null).then().statusCode(200);

    assertEquals("old content", versionContent("history-legacy", versionIds("history-legacy").get(0)));
  }

  @Test
  void restoringAVersionCanBeUndone() throws IOException {
    create("history-restore").then().statusCode(201);
    put("history-restore", "good", null).then().statusCode(200);
    lastEditWas("history-restore", Duration.ofMinutes(11));
    put("history-restore", "bad", null).then().statusCode(200);

    String good = versionIds("history-restore").get(0);
    String version = given().post(TODOS + "/history-restore/history/" + good + "/restore").then().statusCode(200).body("content", is("good")).extract().path("version");
    get("history-restore").then().body("content", is("good")).body("version", is(version));

    List<String> ids = versionIds("history-restore");
    assertEquals("bad", versionContent("history-restore", ids.get(0)));
    given().post(TODOS + "/history-restore/history/" + ids.get(0) + "/restore").then().statusCode(200).body("content", is("bad"));
  }

  @Test
  void theHistoryFollowsARenameAndTheTrash() throws IOException {
    create("history-a").then().statusCode(201);
    put("history-a", "first", null).then().statusCode(200);
    lastEditWas("history-a", Duration.ofMinutes(11));
    put("history-a", "second", null).then().statusCode(200);

    transfer("history-a", "move", "history-b").then().statusCode(200);
    assertEquals(1, versionIds("history-b").size());
    transfer("history-b", "move", "History-B").then().statusCode(200);
    assertEquals(1, versionIds("History-B").size());
    transfer("History-B", "copy", "history-copy").then().statusCode(201);
    assertEquals(0, versionIds("history-copy").size());

    // a new file with an old name starts without history
    create("history-a").then().statusCode(201);
    assertEquals(0, versionIds("history-a").size());

    String id = delete("History-B").then().extract().path("id");
    given().post(TRASH + "/" + id + "/restore").then().statusCode(200);
    assertEquals("first", versionContent("History-B", versionIds("History-B").get(0)));
  }

  @Test
  void versionsAreRemovedWhenTheirTimeIsUp() throws IOException {
    create("history-old").then().statusCode(201);
    // the age of the content doesn't count, but since when it is outdated
    lastEditWas("history-old", Duration.ofDays(90));
    put("history-old", "changed", null).then().statusCode(200);
    assertEquals(1, versionIds("history-old").size());

    Path meta = TODOS_DIR.resolve(".history").resolve("history-old.todo").resolve("history.json");
    Files.writeString(meta, Files.readString(meta).replaceAll("\"replacedAt\" : \"[^\"]+\"", "\"replacedAt\" : \"" + Instant.now().minus(Duration.ofDays(31)) + "\""));
    assertEquals(0, versionIds("history-old").size());
  }

  @Test
  void renameKeepsHiddenFlagAndOrderPosition() {
    create("rename-a").then().statusCode(201);
    create("rename-b").then().statusCode(201);
    given().contentType(ContentType.JSON).body(Map.of("workspaceId", "default", "filenames", List.of("rename-b", "rename-a"))) //
            .put("/api/v1/settings/order").then().statusCode(200);
    setHidden("rename-a", true);

    transfer("rename-a", "move", "renamed-a").then().statusCode(200).body("filename", is("renamed-a"));

    get("rename-a").then().statusCode(404);
    assertEquals(true, listed("renamed-a").get("hidden"));
    given().get("/api/v1/settings").then().body("fileOrder.default", contains("rename-b", "renamed-a"));
  }

  @Test
  void renameOnlyChangingTheCaseWorks() {
    create("case-test").then().statusCode(201);
    transfer("case-test", "move", "Case-Test").then().statusCode(200);
    assertNotNull(listed("Case-Test"));
  }

  @Test
  void renameToATakenNameIsConflict() {
    create("taken-a").then().statusCode(201);
    create("taken-b").then().statusCode(201);
    transfer("taken-a", "move", "taken-b").then().statusCode(409);
  }

  @Test
  void copyCreatesAVisibleDuplicate() {
    create("copy-source").then().statusCode(201);
    put("copy-source", "! original", null).then().statusCode(200);

    transfer("copy-source", "copy", "copy-target").then().statusCode(201).body("content", is("! original"));
    get("copy-source").then().statusCode(200);
    assertEquals(false, listed("copy-target").get("hidden"));
  }

  // --- visibility and order ---

  @Test
  void hiddenFilesStayListedWithFlag() {
    create("hide-test").then().statusCode(201);
    setHidden("hide-test", true);
    assertEquals(true, listed("hide-test").get("hidden"));

    setHidden("hide-test", false);
    assertEquals(false, listed("hide-test").get("hidden"));
  }

  @Test
  void theListFollowsTheStoredOrder() {
    create("order-1").then().statusCode(201);
    create("order-2").then().statusCode(201);
    given().contentType(ContentType.JSON).body(Map.of("workspaceId", "default", "filenames", List.of("order-2", "order-1"))) //
            .put("/api/v1/settings/order").then().statusCode(200);

    List<String> names = list().stream().map(f -> (String) f.get("filename")).toList();
    assertTrue(names.indexOf("order-2") < names.indexOf("order-1"));
    assertEquals(0, names.indexOf("order-2"));
  }

  @Test
  void thePreferredAndroidViewIsStored() {
    given().get("/api/v1/settings").then().body("preferredView", is("editor"));
    given().contentType(ContentType.JSON).body(Map.of("view", "hybrid")).put("/api/v1/settings/view").then() //
            .statusCode(200).body("preferredView", is("hybrid"));
    given().contentType(ContentType.JSON).body(Map.of("view", "table")).put("/api/v1/settings/view").then().statusCode(400);
    given().contentType(ContentType.JSON).body(Map.of("view", "editor")).put("/api/v1/settings/view").then().statusCode(200);
  }

  @Test
  void thePersonalWorkspaceCantBeHidden() {
    given().contentType(ContentType.JSON).body(Map.of("workspaceId", "default", "hidden", true)) //
            .put("/api/v1/settings/hidden").then().statusCode(400);
  }

  // --- path traversal ---

  @Test
  void pathTraversalIsRejected() throws IOException {
    Path outsideFile = TODOS_DIR.getParent().resolve("secret.todo");
    Files.writeString(outsideFile, "secret");

    for (String name : List.of("..%2Fsecret", "..%5Csecret", "%2E%2E%2Fsecret")) {
      int getStatus = given().urlEncodingEnabled(false).get(TODOS + "/" + name).statusCode();
      assertNotEquals(200, getStatus, "GET " + name);

      int putStatus = given().urlEncodingEnabled(false).contentType(ContentType.TEXT).body("overwritten").put(TODOS + "/" + name).statusCode();
      assertNotEquals(200, putStatus, "PUT " + name);

      int postStatus = given().urlEncodingEnabled(false).post(TODOS + "/" + name).statusCode();
      assertNotEquals(201, postStatus, "POST " + name);
    }

    transfer("legacy-open", "copy", "../secret-copy").then().statusCode(400);
    assertEquals("secret", Files.readString(outsideFile));
    assertFalse(Files.exists(TODOS_DIR.getParent().resolve("secret-copy.todo")));
  }

  @Test
  void filenameWithBackslashIsBadRequest() {
    given().urlEncodingEnabled(false).get(TODOS + "/a%5Cb").then() //
            .statusCode(400) //
            .body("errorMessage", containsString("must not contain"));
  }

  @Test
  void workspaceIdsAreNotPaths() {
    given().urlEncodingEnabled(false).get("/api/v1/workspaces/..%2F..%2Fetc/todos").then().statusCode(404);
  }
}
