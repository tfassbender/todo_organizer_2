package net.tfassbender.todo.dto;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * What the server stores about the history of a file (history.json next to the contents of the versions).
 */
public class FileHistoryDto {

  /**
   * Who made the last change (null in auth mode "none") and when that editing session began.
   */
  public String lastEditBy;
  public Instant sessionStart;
  /**
   * Oldest first.
   */
  public List<Version> versions = new ArrayList<>();

  public static class Version {

    public String id;
    /**
     * The last change of this version, and who made it (null if unknown).
     */
    public Instant savedAt;
    public String userId;
    /**
     * When it stopped being the current content - it is kept for a number of days from then on.
     */
    public Instant replacedAt;
  }
}
