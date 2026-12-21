package net.tfassbender.todo.dto;

public class TodoFileDto {

  public TodoFileDto(String filename, String content) {
    this.filename = filename;
    this.content = content;
  }

  public String filename;
  public String content;
  public String icon;
  /**
   * Hash of the content as it is stored on disk. Send it back in the If-Match header of a PUT to detect conflicting edits.
   */
  public String version;
  /**
   * Whether the current user hid the file (only set in workspace listings).
   */
  public Boolean hidden;
}
