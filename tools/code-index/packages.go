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
	"encoding/json"
	"fmt"
	"io"
	"path"
	"regexp"
	"strings"

	"golang.org/x/mod/modfile"
	"golang.org/x/mod/module"
)

type packageRequest struct {
	Module  string `json:"module"`
	Version string `json:"version"`
	Package string `json:"pkg"`
}

var goTag = regexp.MustCompile(`^go1\.([0-9]+)(\.[0-9]+)?$`)
var standardNames = strings.Fields("archive bufio builtin bytes cmp compress container context crypto database debug embed encoding errors expvar flag fmt go hash html image index io iter log maps math mime net os path plugin reflect regexp runtime slices sort strconv strings structs sync syscall testing text time unicode unique unsafe weak")

func resolvePackage(data []byte, pkg string) *packageRequest {
	if module.CheckImportPath(pkg) != nil {
		return nil
	}
	f, err := modfile.Parse("go.mod", data, nil)
	if err != nil {
		return nil
	}
	if f.Module != nil && (pkg == f.Module.Mod.Path || strings.HasPrefix(pkg, f.Module.Mod.Path+"/")) {
		return nil
	}
	for _, root := range standardNames {
		if pkg != root && !strings.HasPrefix(pkg, root+"/") {
			continue
		}
		version := ""
		if f.Go != nil {
			version = "go" + f.Go.Version
		}
		if f.Toolchain != nil && f.Toolchain.Name != "default" {
			version = f.Toolchain.Name
		}
		parts := goTag.FindStringSubmatch(version)
		if parts == nil {
			return nil
		}
		if parts[2] == "" && len(parts[1]) == 2 && parts[1] >= "21" {
			version += ".0"
		}
		return &packageRequest{"go", version, pkg}
	}
	var req *packageRequest
	for _, dep := range f.Require {
		m := dep.Mod
		if pkg != m.Path && !strings.HasPrefix(pkg, m.Path+"/") || module.Check(m.Path, m.Version) != nil {
			continue
		}
		if req == nil || len(m.Path) > len(req.Module) {
			req = &packageRequest{m.Path, m.Version, pkg}
		}
	}
	return req
}

var excludedFile = regexp.MustCompile(`_(windows|plan9|js|wasip1|aix|darwin|dragonfly|freebsd|netbsd|openbsd|solaris|android|ios|386|arm|arm64|loong64|mips\w*|ppc\w*|riscv64|s390x|wasm)(_|\.)`)

// Read one package without extracting any files to disk.
func packageSources(data []byte, dir string) (map[string]string, error) {
	z, err := zip.NewReader(bytes.NewReader(data), int64(len(data)))
	if err != nil {
		return nil, err
	}
	files := map[string]string{}
	remaining := int64(8000000)
	for _, file := range z.File {
		name := path.Base(file.Name)
		if path.Dir(file.Name) != dir || !strings.HasSuffix(name, ".go") || strings.HasSuffix(name, "_test.go") || excludedFile.MatchString(name) || !file.Mode().IsRegular() {
			continue
		}
		if file.UncompressedSize64 > uint64(remaining) || len(files) >= 500 {
			return nil, fmt.Errorf("package too large")
		}
		reader, err := file.Open()
		if err != nil {
			return nil, err
		}
		text, err := io.ReadAll(io.LimitReader(reader, remaining+1))
		reader.Close()
		if err != nil || int64(len(text)) > remaining {
			return nil, fmt.Errorf("invalid Go source")
		}
		remaining -= int64(len(text))
		files[name] = string(text)
	}
	if len(files) == 0 {
		return nil, fmt.Errorf("no Go sources for package")
	}
	return files, nil
}

func packageJSON(data []byte, pkg string, archive bool) string {
	var result any
	if archive {
		files, err := packageSources(data, pkg)
		if err != nil {
			return `{"error":"Cannot read Go package"}`
		}
		result = files
	} else {
		result = resolvePackage(data, pkg)
	}
	b, _ := json.Marshal(result)
	return string(b)
}
