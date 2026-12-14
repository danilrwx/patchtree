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
	"archive/zip"
	"bytes"
	"testing"
)

func TestPackageSelection(t *testing.T) {
	mod := []byte("module example.org/p\ngo 1.24\ntoolchain go1.24.4\nrequire (\n example.org/lib/v2 v2.1.3\n)\n")
	for pkg, want := range map[string]string{"path/filepath": "go1.24.4", "builtin": "go1.24.4", "example.org/lib/v2/p": "v2.1.3"} {
		req := resolvePackage(mod, pkg)
		if req == nil || req.Version != want {
			t.Fatalf("%s: %+v", pkg, req)
		}
	}
	if resolvePackage(mod, "example.org/p/a") != nil || resolvePackage(mod, "fmt/../secret") != nil {
		t.Fatal("unexpected public request")
	}
	if got := resolvePackage([]byte("go 1.25\n"), "fmt"); got == nil || got.Version != "go1.25.0" {
		t.Fatal(got)
	}
}

func TestPackageContents(t *testing.T) {
	var buf bytes.Buffer
	w := zip.NewWriter(&buf)
	const dir = "example.org/lib@v1.0.0/sub"
	for _, name := range []string{"a.go", "a_windows.go", "a_test.go", "child/sub.go"} {
		f, _ := w.Create(dir + "/" + name)
		f.Write([]byte("package sub"))
	}
	w.Close()
	files, err := packageSources(buf.Bytes(), dir)
	if err != nil || len(files) != 1 || files["a.go"] != "package sub" {
		t.Fatal(files, err)
	}
}
