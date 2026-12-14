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

//go:build !js

package main

import (
	"encoding/json"
	"io"
	"os"
)

func main() {
	if len(os.Args) == 3 && (os.Args[1] == "module" || os.Args[1] == "package") {
		data, err := io.ReadAll(io.LimitReader(os.Stdin, 32000001))
		if err != nil || len(data) > 32000000 {
			os.Exit(1)
		}
		os.Stdout.WriteString(packageJSON(data, os.Args[2], os.Args[1] == "package"))
		return
	}
	if len(os.Args) != 1 {
		os.Exit(1)
	}
	var in fileSnapshot
	if err := json.NewDecoder(os.Stdin).Decode(&in); err != nil {
		os.Exit(1)
	}
	result, err := indexFile(in)
	if err != nil {
		os.Exit(1)
	}
	if json.NewEncoder(os.Stdout).Encode(result.Files[in.Path]) != nil {
		os.Exit(1)
	}
}
