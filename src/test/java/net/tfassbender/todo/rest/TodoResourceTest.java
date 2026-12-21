package net.tfassbender.todo.rest;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
@TestProfile(TempTodosDirProfile.class)
class TodoResourceTest {

  private static final Path TODOS_DIR = TempTodosDirProfile.TODOS_DIR;

  private static Response create(String filename) {
    return given().pathParam("name", filename).post("/todos/{name}");
  }

  private static Response put(String filename, String content, String ifMatch) {
    var request = given().pathParam("name", filename).contentType(ContentType.TEXT).body(content);
    if (ifMatch != null) {
      request.header("If-Match", ifMatch);
    }
    return request.put("/todos/{name}");
  }

  private static List<String> openedFilenames() {
    return given().get("/todos/opened").then().statusCode(200).extract().jsonPath().getList("filename", String.class);
  }

  // --- create / read ---

  @Test
  void createReturnsNewFileWithVersion() {
    create("create-test").then() //
            .statusCode(201) //
            .header("ETag", notNullValue()) //
            .body("filename", is("create-test")) //
            .body("content", startsWith("# create-test")) //
            .body("icon", is("icon_todo_small.png")) //
            .body("version", notNullValue());

    assertTrue(Files.exists(TODOS_DIR.resolve("create-test.todo")));
    assertTrue(openedFilenames().contains("create-test"));
  }

  @Test
  void createExistingFileIsConflict() {
    create("create-twice").then().statusCode(201);
    create("create-twice").then().statusCode(409).body("errorMessage", containsString("already exists"));
  }

  @Test
  void getReturnsContentAndVersion() {
    String version = create("get-test").then().statusCode(201).extract().path("version");

    given().pathParam("name", "get-test").get("/todos/{name}").then() //
            .statusCode(200) //
            .header("ETag", containsString(version)) //
            .body("content", startsWith("# get-test")) //
            .body("version", is(version));
  }

  @Test
  void getMissingFileIsNotFound() {
    given().get("/todos/does-not-exist").then().statusCode(404).body("errorMessage", notNullValue());
  }

  @Test
  void filenamesWithSpecialCharactersWork() {
    String filename = "special # name 100%";
    create(filename).then().statusCode(201);
    put(filename, "! important", null).then().statusCode(200).body("icon", is("icon_important_small.png"));

    given().pathParam("name", filename).get("/todos/{name}").then().statusCode(200).body("content", is("! important"));
  }

  // --- list ---

  @Test
  void listWithoutContentDoesNotReadFiles() {
    create("list-test").then().statusCode(201);

    // sent exactly like the frontend does it: a query parameter without a value
    given().urlEncodingEnabled(false).get("/todos?no-content").then() //
            .statusCode(200) //
            .body("find { it.filename == 'list-test' }", notNullValue()) //
            .body("content", everyItem(nullValue())) //
            .body("icon", everyItem(nullValue()));

    given().get("/todos").then() //
            .statusCode(200) //
            .body("find { it.filename == 'list-test' }.content", startsWith("# list-test"));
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

    // device B still has the old version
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

    given().get("/todos/no-if-match").then().body("content", is("second"));
  }

  @Test
  void updateMissingFileIsNotFound() {
    put("update-missing", "content", null).then().statusCode(404);
  }

  @Test
  void updateLeavesNoTempFilesAndCreatesDailyBackup() throws IOException {
    create("backup-test").then().statusCode(201);
    put("backup-test", "changed once", null).then().statusCode(200);
    put("backup-test", "changed twice", null).then().statusCode(200);

    try (Stream<Path> files = Files.list(TODOS_DIR)) {
      assertTrue(files.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")));
    }

    // the backup keeps the state before the first change of the day
    Path backup = TODOS_DIR.resolve(".backup").resolve(LocalDate.now().toString()).resolve("backup-test.todo");
    assertTrue(Files.readString(backup).startsWith("# backup-test"));
  }

  // --- open / close / order ---

  @Test
  void openingAnOpenFileTwiceAddsNoDuplicate() {
    create("open-twice").then().statusCode(201); // creating also opens it

    given().post("/todos/opened/open-twice").then().statusCode(200).body("filename", is("open-twice"));
    given().post("/todos/opened/open-twice").then().statusCode(200);

    assertEquals(1, openedFilenames().stream().filter("open-twice"::equals).count());
  }

  @Test
  void openMissingFileIsNotFound() {
    given().post("/todos/opened/open-missing").then().statusCode(404);
  }

  @Test
  void closeRemovesFileFromOpened() {
    create("close-test").then().statusCode(201);
    given().delete("/todos/opened/close-test").then().statusCode(200);

    assertFalse(openedFilenames().contains("close-test"));
    // the file itself still exists
    given().get("/todos/close-test").then().statusCode(200);
  }

  @Test
  void orderIsStored() {
    create("order-a").then().statusCode(201);
    create("order-b").then().statusCode(201);

    given().contentType(ContentType.JSON).body(List.of("order-b", "order-a")).put("/todos/order").then().statusCode(200);

    assertEquals(List.of("order-b", "order-a"), openedFilenames());
  }

  @Test
  void orderWithUnknownFileIsNotFound() {
    given().contentType(ContentType.JSON).body(List.of("order-unknown")).put("/todos/order").then().statusCode(404);
  }

  @Test
  void emptyOrderIsBadRequest() {
    given().contentType(ContentType.JSON).body(List.of()).put("/todos/order").then().statusCode(400);
  }

  // --- path traversal ---

  @Test
  void pathTraversalIsRejected() throws IOException {
    Path outsideFile = TODOS_DIR.getParent().resolve("secret.todo");
    Files.writeString(outsideFile, "secret");

    for (String name : List.of("..%2Fsecret", "..%5Csecret", "%2E%2E%2Fsecret")) {
      int getStatus = given().urlEncodingEnabled(false).get("/todos/" + name).statusCode();
      assertNotEquals(200, getStatus, "GET " + name);

      int putStatus = given().urlEncodingEnabled(false).contentType(ContentType.TEXT).body("overwritten").put("/todos/" + name).statusCode();
      assertNotEquals(200, putStatus, "PUT " + name);

      int postStatus = given().urlEncodingEnabled(false).post("/todos/" + name).statusCode();
      assertNotEquals(201, postStatus, "POST " + name);
    }

    assertEquals("secret", Files.readString(outsideFile));
    assertFalse(Files.exists(TODOS_DIR.getParent().resolve("x.todo")));
  }

  @Test
  void filenameWithBackslashIsBadRequest() {
    given().urlEncodingEnabled(false).get("/todos/a%5Cb").then() //
            .statusCode(400) //
            .body("errorMessage", containsString("must not contain"));
  }

  // --- auth mode "none" ---

  @Test
  void noLoginInAuthModeNone() {
    given().get("/auth/status").then().statusCode(200).body("authMode", is("none"));
    given().contentType(ContentType.JSON).body("{}").post("/auth/login").then().statusCode(404);
    given().contentType(ContentType.JSON).body("{}").post("/auth/register").then().statusCode(404);
  }

  // --- version ---

  @Test
  void versionIsReturned() {
    given().get("/todos/version").then().statusCode(200).body("version", notNullValue());
  }
}
