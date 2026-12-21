package net.tfassbender.todo.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * A directory of todo files with members, stored as workspace.json.
 */
public class WorkspaceDto {

  public static final String ROLE_OWNER = "owner";
  public static final String ROLE_EDITOR = "editor";
  public static final String ROLE_VIEWER = "viewer";

  public String id;
  public String name;
  /**
   * A user's personal workspace can't be shared or hidden.
   */
  public boolean personal;
  public List<Member> members = new ArrayList<>();

  public static class Member {

    public String userId;
    public String role;

    public Member() {}

    public Member(String userId, String role) {
      this.userId = userId;
      this.role = role;
    }
  }
}
