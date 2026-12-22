package net.tfassbender.todo.dto;

import java.time.Instant;

/**
 * An earlier version of a file, as the API returns it.
 */
public class FileVersionDto {

  public String id;
  /**
   * The last change of this version.
   */
  public Instant savedAt;
  /**
   * Display name of the user who made it; null if unknown and in auth mode "none".
   */
  public String author;
  /**
   * Null in listings.
   */
  public String content;
}
