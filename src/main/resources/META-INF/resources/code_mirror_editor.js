const editor = CodeMirror.fromTextArea(document.getElementById('editor'), {
  mode: 'markdown',
  theme: 'todo', // editor_highlighting.css,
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

// The line type rules come from the backend (line-types.json) - the same rules decide the file icons
// and are used by the Android app, so they are defined only once.
let lineRules = [];

fetch('/api/v1/line-types')
  .then(res => res.json())
  .then(lineTypes => {
    lineRules = lineTypes.rules.map(rule => ({ regex: new RegExp(rule.pattern), cssClass: rule.cssClass }));
    addHighlighting();
  })
  .catch(err => console.error("Failed to load the line type rules:", err));

// The class of a line; the first matching rule wins
function lineClass(line) {
  return lineRules.find(r => r.regex.test(line))?.cssClass;
}

function addHighlighting(cm = editor) {
  const totalLines = cm.lineCount();

  for (let i = 0; i < totalLines; i++) {
    const line = cm.getLine(i);

    // Remove all previously applied custom line classes
    cm.removeLineClass(i, "wrap", null);

    const cssClass = lineClass(line);
    if (cssClass) {
      cm.addLineClass(i, "wrap", cssClass);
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
    setUnsavedChanges(true);
    debouncedSave();
  }
  addHighlighting();
});
