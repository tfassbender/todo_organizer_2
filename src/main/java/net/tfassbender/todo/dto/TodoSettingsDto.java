package net.tfassbender.todo.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A user's view settings: which files and workspaces are hidden, and the order of the files in the sidebar.
 * New files are visible by default.
 */
public class TodoSettingsDto {

  /**
   * Hidden filenames by workspace id.
   */
  public Map<String, List<String>> hiddenFiles = new HashMap<>();
  /**
   * Ids of hidden (shared) workspaces. The personal workspace can't be hidden.
   */
  public List<String> hiddenWorkspaces = new ArrayList<>();
  /**
   * Sidebar order of the filenames by workspace id. Files missing here come last, sorted by name.
   */
  public Map<String, List<String>> fileOrder = new HashMap<>();
  /**
   * The view the Android app opens files in: "editor" (styled text) or "hybrid" (one row per line).
   */
  public String preferredView = VIEW_EDITOR;

  public static final String VIEW_EDITOR = "editor";
  public static final String VIEW_HYBRID = "hybrid";

  /**
   * Format of version 2 (open/close instead of hidden/visible). Only read, to migrate old settings files: files that
   * are not in this list become hidden.
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public List<String> openedFiles;
}
