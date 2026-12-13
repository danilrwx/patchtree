// Copyright 2026 Daniil Antoshin
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//     http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package main

import (
	"fmt"
	"go/ast"
	"go/parser"
	"go/token"
	"go/types"
	"maps"
	"path"
	"slices"
	"strings"
)

// A file snapshot contains the active file and only the peers and imports a
// reader has requested so far. The caller owns the revision and source cache.
type fileSnapshot struct {
	Path                 string
	Sources              map[string]string
	Imports              map[string]string // import name to directory
	Repository, Revision string
}

func indexFile(s fileSnapshot) (navigation, error) {
	idx := &goIndexer{
		fset: token.NewFileSet(), sizes: types.SizesFor("gc", "amd64"),
		lines: make(map[string][]string), checked: make(map[string]*types.Package),
		result: navigation{Version: 1, Repository: s.Repository, Revision: s.Revision, Files: make(map[string]map[int]*sourceLine)},
	}
	groups := make(map[string][]*ast.File)
	var active *ast.File
	for _, p := range slices.Sorted(maps.Keys(s.Sources)) {
		if !strings.HasSuffix(p, ".go") || strings.HasSuffix(p, "_test.go") && (!strings.HasSuffix(s.Path, "_test.go") || path.Dir(s.Path) != path.Dir(p)) {
			continue
		}
		f, _ := parser.ParseFile(idx.fset, p, s.Sources[p], parser.SkipObjectResolution)
		if f == nil {
			continue
		}
		if p == s.Path {
			active = f
		}
		idx.lines[p] = strings.Split(s.Sources[p], "\n")
		groups[path.Dir(p)] = append(groups[path.Dir(p)], f)
	}
	if active == nil {
		return navigation{}, fmt.Errorf("missing active Go source")
	}
	for name, dir := range s.Imports {
		if files := groups[dir]; len(files) > 0 {
			// Only exported declarations are needed to resolve selectors.
			idx.checked[name], _ = idx.check("", name, "", files, nil, false, goCacheHit{found: true, clean: true})
		}
	}
	files := slices.DeleteFunc(groups[path.Dir(s.Path)], func(f *ast.File) bool { return f.Name.Name != active.Name.Name })
	_, _ = idx.check("", "patchtree.local/active", "", files, idx, false, goCacheHit{})
	sortGoRows(idx.result.Files)
	// The next file gets its own snapshot when opened.
	idx.result.Files = map[string]map[int]*sourceLine{s.Path: idx.result.Files[s.Path]}
	return idx.result, nil
}
