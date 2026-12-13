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
	"strings"
	"testing"
)

func TestFocusedReceiver(t *testing.T) {
	line := "func use(a A,b B){ /* Ω🌱 */ a.Run(); b.Run() }"
	s := fileSnapshot{Path: "pkg/use.go", Sources: map[string]string{
		"pkg/use.go":    "package p\n" + line,
		"pkg/a.go":      "package p\ntype A struct{}\nfunc (A) Run(){}",
		"pkg/b.go":      "package p\ntype B struct{}\nfunc (B) Run(){}",
		"other/file.go": "package p\ntype A struct{}",
	}}
	refs := fileRefs(t, s)
	got := map[int]string{}
	for _, r := range refs {
		if r.Name == "Run" && r.Line == 2 && r.TargetLine == 3 {
			got[r.Start] = r.Path
		}
	}
	if got[strings.Index(line, "Run")] != "pkg/a.go" || got[strings.LastIndex(line, "Run")] != "pkg/b.go" {
		t.Fatal(refs)
	}
}

func TestFocusedImportedSelector(t *testing.T) {
	s := fileSnapshot{Path: "vm/a.go", Sources: map[string]string{
		"vm/a.go":                         "package vm\nimport fw \"example.org/internal/framework\"\nvar f *fw.Framework\ntype T struct {Framework int}",
		"internal/framework/framework.go": "package framework\ntype Framework struct{}",
	}, Imports: map[string]string{"example.org/internal/framework": "internal/framework"}}
	for _, r := range fileRefs(t, s) {
		if r.Line == 3 && r.Name == "Framework" && r.Path == "internal/framework/framework.go" && r.TargetLine == 2 {
			return
		}
	}
	t.Fatal(fileRefs(t, s))
}

func TestFocusedBuiltin(t *testing.T) {
	s := fileSnapshot{Path: "use.go", Sources: map[string]string{
		"use.go":                              "package p\nvar _ = len(\"name\")",
		"/@go/go@go1.24.4/builtin/builtin.go": "package builtin\nfunc len(v Type) int",
	}, Imports: map[string]string{"builtin": "/@go/go@go1.24.4/builtin"}}
	for _, r := range fileRefs(t, s) {
		if r.Name == "len" && r.Line == 2 && r.TargetLine == 2 {
			return
		}
	}
	t.Fatal(fileRefs(t, s))
}

type fileRef struct {
	Line, Start, TargetLine int
	Path, Name              string
}

func fileRefs(t *testing.T, s fileSnapshot) []fileRef {
	t.Helper()
	n, err := indexFile(s)
	if err != nil {
		t.Fatal(err)
	}
	var result []fileRef
	for line, row := range n.Files[s.Path] {
		for _, r := range row.Spans {
			for _, loc := range r.Targets {
				result = append(result, fileRef{line, r.Start, loc.Line, loc.Path, row.Text[r.Start:r.End]})
			}
		}
	}
	return result
}
