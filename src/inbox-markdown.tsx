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

import { marked, type Token } from "marked";
import type { JSX } from "solid-js";
// Render Markdown as elements. Never inject server HTML or load embedded remote images.
export function Markdown(props: {
  text: string;
  repo: string;
  toggle?: (index: number, checked: boolean) => Promise<void>;
  busy?: boolean;
}) {
  let index = 0;
  function checkbox(text: string, checked: boolean, id: number) {
    return (
      <input
        type="checkbox"
        aria-label={text.split("\n")[0]}
        disabled={!props.toggle}
        aria-disabled={props.busy || !props.toggle}
        checked={checked}
        onChange={async (event) => {
          const input = event.currentTarget;
          const value = input.checked;
          if (!props.toggle || props.busy) {
            input.checked = !value;
            return;
          }
          try {
            await props.toggle(id, value);
          } catch {
            input.checked = !value;
          }
        }}
      />
    );
  }
  function nodes(tokens: Token[]): JSX.Element {
    return tokens.map((t): JSX.Element => {
      const child = () => ("tokens" in t && t.tokens ? nodes(t.tokens) : "text" in t ? t.text : t.raw);
      switch (t.type) {
        case "space":
          return null;
        case "heading":
          return <h4>{child()}</h4>;
        case "paragraph":
          return <p>{child()}</p>;
        case "strong":
          return <strong>{child()}</strong>;
        case "em":
          return <em>{child()}</em>;
        case "del":
          return <del>{child()}</del>;
        case "hr":
          return <hr />;
        case "br":
          return <br />;
        case "blockquote":
          return <blockquote>{child()}</blockquote>;
        case "code":
          return (
            <pre>
              <code>{t.text}</code>
            </pre>
          );
        case "codespan":
          return <code>{t.text}</code>;
        case "list":
          return t.ordered ? <ol>{nodes(t.items)}</ol> : <ul>{nodes(t.items)}</ul>;
        case "list_item":
          return (
            <li classList={{ task: t.task }}>
              {t.task && checkbox(t.text, !!t.checked, index++)}
              {child()}
            </li>
          );
        case "table":
          return (
            <div class="table">
              <table>
                <thead>
                  <tr>
                    {t.header.map((c: { tokens: Token[] }) => (
                      <th>{nodes(c.tokens)}</th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {t.rows.map((r: { tokens: Token[] }[]) => (
                    <tr>
                      {r.map((c) => (
                        <td>{nodes(c.tokens)}</td>
                      ))}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          );
        case "link":
        case "image": {
          try {
            const u = new URL(t.href, props.repo);
            if (["https:", "http:"].includes(u.protocol))
              return (
                <a target="_blank" rel="noreferrer" href={u.href}>
                  {child() || u.host}
                </a>
              );
          } catch {}
          return child();
        }
        case "html":
          return t.raw.replace(/<!--[\s\S]*?-->/g, "");
        case "text":
          return child();
        default:
          return t.raw;
      }
    });
  }
  function content() {
    index = 0;
    try {
      return nodes(marked.lexer(props.text));
    } catch {
      return props.text;
    }
  }
  return <div class="markdown">{content()}</div>;
}
