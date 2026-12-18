globalThis.createOpenhabTypeScriptLanguageService = resourceReader => {
  const root = '/openhab-lsp';
  const documents = new Map();
  const staticFileNames = [`${root}/javascript-lsp/openhab-globals.d.ts`];
  const compilerOptions = {
    allowJs: true,
    checkJs: false,
    lib: ['es2022'],
    module: ts.ModuleKind.CommonJS,
    moduleResolution: ts.ModuleResolutionKind.Node10,
    noEmit: true,
    skipLibCheck: true,
    strict: false,
    target: ts.ScriptTarget.ES2022,
    types: []
  };

  function normalize(fileName) {
    return ts.normalizePath(fileName);
  }

  function resourcePath(fileName) {
    const normalized = normalize(fileName);
    if (normalized === `${root}/javascript-lsp/openhab-globals.d.ts`) {
      return 'javascript-lsp/openhab-globals.d.ts';
    }

    const resourceRoot = `${root}/node_modules/`;
    if (normalized.startsWith(resourceRoot)) {
      return `javascript-lsp/${normalized.substring(root.length + 1)}`;
    }
    return undefined;
  }

  function readResource(fileName) {
    const path = resourcePath(fileName);
    return path ? resourceReader.readResource(path) : null;
  }

  const host = {
    getCompilationSettings: () => compilerOptions,
    getCurrentDirectory: () => root,
    getDefaultLibFileName: () => `${root}/node_modules/typescript/lib/lib.es2022.d.ts`,
    getScriptFileNames: () => [...staticFileNames, ...documents.keys()],
    getScriptVersion: fileName => documents.get(normalize(fileName))?.version ?? '0',
    getScriptSnapshot: fileName => {
      const text = documents.get(normalize(fileName))?.text ?? readResource(fileName);
      return text === null || text === undefined ? undefined : ts.ScriptSnapshot.fromString(text);
    },
    fileExists: fileName => documents.has(normalize(fileName)) || readResource(fileName) !== null,
    readFile: fileName => documents.get(normalize(fileName))?.text ?? readResource(fileName) ?? undefined,
    directoryExists: directoryName => normalize(directoryName).startsWith(`${root}/`),
    getDirectories: () => [],
    readDirectory: () => [],
    getNewLine: () => '\n',
    useCaseSensitiveFileNames: () => true,
    resolveModuleNames: (moduleNames, containingFile) => moduleNames.map(moduleName =>
      ts.resolveModuleName(moduleName, containingFile, compilerOptions, host).resolvedModule
    )
  };

  const languageService = ts.createLanguageService(host);

  function displayParts(parts) {
    return parts ? ts.displayPartsToString(parts) : '';
  }

  function completionDetails(fileName, offset, entry) {
    const details = languageService.getCompletionEntryDetails(
      fileName,
      offset,
      entry.name,
      undefined,
      entry.source,
      {},
      entry.data
    );
    return {
      label: entry.name,
      kind: entry.kind,
      detail: details ? displayParts(details.displayParts) : '',
      documentation: details ? displayParts(details.documentation) : ''
    };
  }

  return {
    updateDocument(fileName, text, version) {
      documents.set(normalize(fileName), { text, version });
    },
    removeDocument(fileName) {
      documents.delete(normalize(fileName));
    },
    completions(fileName, offset) {
      const info = languageService.getCompletionsAtPosition(fileName, offset, {});
      return info ? info.entries.map(entry => completionDetails(fileName, offset, entry)) : [];
    },
    hover(fileName, offset) {
      const info = languageService.getQuickInfoAtPosition(fileName, offset);
      if (!info) {
        return null;
      }
      return {
        display: displayParts(info.displayParts),
        documentation: displayParts(info.documentation),
        start: info.textSpan.start,
        length: info.textSpan.length
      };
    }
  };
};
