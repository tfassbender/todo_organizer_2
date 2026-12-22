document.getElementById("search-button").addEventListener("click", searchTodos);
document.getElementById("search-input").addEventListener("keydown", function (e) {
  if (e.key === "Enter") searchTodos();
});

document.getElementById('clear-button').addEventListener('click', () => {
  const searchInput = document.getElementById('search-input');
  const searchResults = document.getElementById('search-results');

  searchInput.value = '';               // Clear input field
  searchResults.innerHTML = '';         // Clear results display
});

function searchTodos() {
  const query = document.getElementById("search-input").value.trim().toLowerCase();
  const resultContainer = document.getElementById("search-results");
  resultContainer.innerHTML = '';

  if (!query) return;

  const results = [];

  // every file the sidebar shows, in all workspaces
  visibleFiles().forEach(({ workspace, file }) => {
    if (!file.content) return;

    const lines = file.content.split('\n');
    lines.forEach((line, index) => {
      if (line.toLowerCase().includes(query)) {
        const matchIndex = line.toLowerCase().indexOf(query);
        if (matchIndex !== -1) {
          const start = Math.max(0, matchIndex - 100);
          const end = Math.min(line.length, matchIndex + query.length + 100);
          const croppedLine = (start > 0 ? '…' : '') + line.substring(start, end) + (end < line.length ? '…' : '');

          results.push({
            workspaceId: workspace.id,
            // files of shared workspaces are shown as "workspace / file"
            label: workspace.personal ? file.filename : `${workspace.name} / ${file.filename}`,
            filename: file.filename,
            lineNumber: index + 1,
            line: croppedLine
          });
        }

      }
    });
  });

  if (results.length === 0) {
    resultContainer.textContent = 'No matches found.';
    return;
  }

  results.forEach(result => {
    const item = document.createElement('div');
    item.className = 'search-result';

    // Built from DOM nodes, never innerHTML: the todo text and filename may contain HTML
    const filenameEl = document.createElement('strong');
    filenameEl.textContent = result.label;
    item.appendChild(filenameEl);
    item.appendChild(document.createTextNode(` (line ${result.lineNumber}): `));
    appendHighlightedText(item, result.line, query);

    item.addEventListener('click', () => {
      selectFile(result.workspaceId, result.filename);
      closeMobileDrawer();
    });
    resultContainer.appendChild(item);
  });
}

// Appends the line as text nodes, wrapping every match of the query in a <mark>
function appendHighlightedText(parent, line, query) {
  const regex = new RegExp(escapeRegex(query), 'gi');
  let lastIndex = 0;
  let match;
  while ((match = regex.exec(line)) !== null) {
    parent.appendChild(document.createTextNode(line.substring(lastIndex, match.index)));
    const mark = document.createElement('mark');
    mark.textContent = match[0];
    parent.appendChild(mark);
    lastIndex = match.index + match[0].length;
  }
  parent.appendChild(document.createTextNode(line.substring(lastIndex)));
}
