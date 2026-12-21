package net.tfassbender.todo.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * A workspace as the current user sees it: with their own role and the members' display names.
 */
public class WorkspaceViewDto {

  public String id;
  public String name;
  public boolean personal;
  /**
   * The current user's role: owner, editor or viewer.
   */
  public String role;
  public boolean hidden;
  public List<MemberView> members = new ArrayList<>();

  public static class MemberView {

    public String userId;
    public String displayName;
    public String role;

    public MemberView(String userId, String displayName, String role) {
      this.userId = userId;
      this.displayName = displayName;
      this.role = role;
    }
  }
}
