package net.tfassbender.todo.dto;

import java.time.Instant;
import java.util.List;

/**
 * The deleted files of a workspace, newest first.
 */
public class TrashDto {

  /**
   * After this many days a deleted file is removed for good.
   */
  public int keepDays;
  public List<TrashedFile> files;

  public static class TrashedFile {

    public String id;
    public String filename;
    public Instant deletedAt;
    /**
     * Display name; null if unknown and in auth mode "none".
     */
    public String deletedBy;
    /**
     * Null in listings.
     */
    public String content;
  }
}
