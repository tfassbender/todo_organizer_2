package net.tfassbender.todo.dto;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * What the server stores about a deleted file (info.json next to its content and history).
 */
public class TrashInfoDto {

  public String id;
  public String filename;
  public Instant deletedAt;
  /**
   * User id; null in auth mode "none".
   */
  public String deletedBy;
  /**
   * Where the file was in each member's list (by user id, "" in auth mode "none"), to put it back there.
   */
  public Map<String, Position> positions = new HashMap<>();

  public static class Position {

    public boolean hidden;
    /**
     * Index in the user's file order, -1 if it had none.
     */
    public int order = -1;
  }
}
