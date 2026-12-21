const editor = CodeMirror.fromTextArea(document.getElementById('editor'), {
  mode: 'markdown',
  theme: 'dracula',
  lineNumbers: true,
  lineWrapping: true,
  keyMap: 'sublime',
  indentUnit: 2,
  tabSize: 2,
  indentWithTabs: false,
  extraKeys: {
    'Ctrl-S': function(cm) {
      // do nothing on Ctrl-S to prevent default browser save (content will be saved automatically on every change)
    },
    'Ctrl-D': function(cm) {
      if (cm.getOption('readOnly')) return;
      const line = cm.getCursor().line;
      cm.replaceRange("", { line, ch: 0 }, { line: line + 1, ch: 0 });
    },
    'Ctrl-Alt-D': function(cm) {
      toggleLinePrefix(cm, '/ ');
      return true; // Prevent default behavior
    },
    'Ctrl-Alt-C': function(cm) {
      toggleLinePrefix(cm, '// ');
      return true; // Prevent default behavior
    },
    'Ctrl-Alt-I': function(cm) {
      toggleLinePrefix(cm, '! ');
      return true; // Prevent default behavior
    },
    'Ctrl-Alt-A': function(cm) {
      toggleLinePrefix(cm, '? ');
      return true; // Prevent default behavior
    },
    'Ctrl-Alt-S': function(cm) {
      toggleLinePrefix(cm, '/- ');
      return true; // Prevent default behavior
    },
    'Ctrl-Alt-1': function(cm) {
      toggleLinePrefix(cm, '# ');
      return true; // Prevent default behavior
    },
    'Ctrl-Alt-2': function(cm) {
      toggleLinePrefix(cm, '## ');
      return true; // Prevent default behavior
    },
    'Ctrl-Alt-3': function(cm) {
      toggleLinePrefix(cm, '### ');
      return true; // Prevent default behavior
    },
    'Ctrl-Alt-4': function(cm) {
      toggleLinePrefix(cm, '#### ');
      return true; // Prevent default behavior
    },
    'Tab': function(cm) {
      if (cm.somethingSelected()) {
        cm.indentSelection("add");
      } else {
        cm.replaceSelection("  ", "end");
      }
    },
  }
});

// Make the editor globally accessible
window.cm = editor;

function addHighlighting() {
  const totalLines = editor.lineCount();

  for (let i = 0; i < totalLines; i++) {
    const line = editor.getLine(i);
    const trimmed = line.trim();

    // Remove all previously applied custom line classes
    editor.removeLineClass(i, "wrap", null);

    // Headings
    if (/^#### /.test(line)) {
      editor.addLineClass(i, "wrap", "line-headline-4");
    } else if (/^### /.test(line)) {
      editor.addLineClass(i, "wrap", "line-headline-3");
    } else if (/^## /.test(line)) {
      editor.addLineClass(i, "wrap", "line-headline-2");
    } else if (/^# /.test(line)) {
      editor.addLineClass(i, "wrap", "line-headline-1");
    }

    // Other prefixes (ignore leading whitespace)
    else if (/^\s*!/.test(line)) {
      editor.addLineClass(i, "wrap", "line-important");
    } else if (/^\s*\?/.test(line)) {
      editor.addLineClass(i, "wrap", "line-question");
    } else if (/^\s*\/\/\-/.test(line)) {
      editor.addLineClass(i, "wrap", "line-struck-comment");
    } else if (/^\s*\/\/ /.test(line)) {
      editor.addLineClass(i, "wrap", "line-comment");
    } else if (/^\s*\/ /.test(line)) {
      editor.addLineClass(i, "wrap", "line-done");
    } else if (/^\s*>/.test(line)) {
      editor.addLineClass(i, "wrap", "line-result");
    } else if (/^\s*\/-/.test(line)) {
      editor.addLineClass(i, "wrap", "line-struck");
    }
  }
}

function toggleLinePrefix(cm, prefix) {
  // readOnly only blocks typing - changes through the API (shortcuts, toolbar) must be stopped here
  if (cm.getOption('readOnly')) return;
  const selections = cm.listSelections();

  cm.operation(() => {
    selections.forEach(sel => {
      const fromLine = sel.from().line;
      const toLine = sel.to().line;

      const allPrefixed = [];
      for (let i = fromLine; i <= toLine; i++) {
        const lineContent = cm.getLine(i);
        allPrefixed.push(lineContent.trimStart().startsWith(prefix));
      }

      const shouldRemove = allPrefixed.every(Boolean);

      for (let i = fromLine; i <= toLine; i++) {
        const lineContent = cm.getLine(i);

        if (shouldRemove) {
          const updated = lineContent.replace(new RegExp(`^(\\s*)${escapeRegex(prefix)}`), '$1');
          cm.replaceRange(updated, { line: i, ch: 0 }, { line: i, ch: lineContent.length });
        } else {
          // Add prefix at the start, keep original content (including spaces)
          const updated = `${prefix}${lineContent}`;
          cm.replaceRange(updated, { line: i, ch: 0 }, { line: i, ch: lineContent.length });
        }
      }
    });
  });
}


// Utility to escape regex special characters (also used by search.js)
function escapeRegex(s) {
  return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

function debounce(func, delay) {
  let timeout = null;
  const debounced = function(...args) {
    clearTimeout(timeout);
    timeout = setTimeout(() => {
      timeout = null;
      func.apply(this, args);
    }, delay);
  };
  // Run a pending call immediately, e.g. before the tab is hidden and possibly frozen by the browser
  debounced.flush = function() {
    if (timeout === null) return;
    clearTimeout(timeout);
    timeout = null;
    func();
  };
  // Drop a pending call, e.g. when the content it would save was just replaced
  debounced.cancel = function() {
    clearTimeout(timeout);
    timeout = null;
  };
  return debounced;
}

const debouncedSave = debounce(() => {
  const content = editor.getValue();
  sendContentToBackend(content);
}, 300);  // 300 ms delay

// Run on load
addHighlighting();

// Run on change
editor.on('change', (cm, change) => {
  // Content set via setValue() was just loaded from the backend, so there is nothing to save
  if (change.origin !== 'setValue' && !cm.getOption('readOnly')) {
    hasUnsavedChanges = true;
    debouncedSave();
  }
  addHighlighting();
});
