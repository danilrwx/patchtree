// The reader exchanges plain UTF-16LE text and ranges, never executable code.
#include <tree_sitter/api.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <regex.h>
#include <unistd.h>

typedef struct {
    const char *name;
    const TSLanguage *(*language)(void);
    const char *query;
} Grammar;
#include "languages.h"

static char input[4 * 1024 * 1024 + 1];

static bool accepts(const TSQuery *q, TSQueryMatch m) {
    uint32_t count, len;
    const TSQueryPredicateStep *steps = ts_query_predicates_for_pattern(q, m.pattern_index, &count);
    for (uint32_t i=0; i<count; i++) {
        uint32_t start = i;
        while (i<count && steps[i].type != TSQueryPredicateStepTypeDone) i++;
        if (i-start<3 || steps[start+1].type != TSQueryPredicateStepTypeCapture) continue;
        const char *op = ts_query_string_value_for_id(q, steps[start].value_id, &len);
        for (unsigned j=0; j<m.capture_count; j++) {
            if (m.captures[j].index != steps[start+1].value_id) continue;
            TSNode node = m.captures[j].node;
            char token[512];
            unsigned a=ts_node_start_byte(node), b=ts_node_end_byte(node);
            if ((b-a)/2 >= sizeof token || b>sizeof input) return false;
            for (unsigned k=a;k<b;k+=2) token[(k-a)/2]=input[k+1]?'?':input[k];
            token[(b-a)/2]=0;
            bool matched=false;
            for (uint32_t k=start+2; k<i; k++) {
                if (steps[k].type != TSQueryPredicateStepTypeString) continue;
                const char *value=ts_query_string_value_for_id(q,steps[k].value_id,&len);
                if (!strcmp(op,"match?")) {
                    regex_t re;
                    if (!regcomp(&re,value,REG_EXTENDED|REG_NOSUB)) {
                        matched=!regexec(&re,token,0,NULL,0);
                        regfree(&re);
                    }
                } else if (!strcmp(op,"eq?") || !strcmp(op,"any-of?")) {
                    matched |= !strcmp(token,value);
                } else matched=true;
            }
            if (!matched) return false;
        }
    }
    return true;
}

int main(int argc, char **argv) {
    if (argc != 2) return 1;
    alarm(8);
    const Grammar *g=NULL;
    for (unsigned i=0; i<sizeof grammars/sizeof *grammars; ++i)
        if (!strcmp(grammars[i].name,argv[1])) g=&grammars[i];
    if (!g) return 2;
    uint32_t offset;
    TSQueryError error;
    const TSLanguage *lang=g->language();
    TSQuery *q=ts_query_new(lang,g->query,strlen(g->query),&offset,&error);
    if (!q) {
        fprintf(stderr,"%s: query error %d at %.50s\n",g->name,error,g->query+offset);
        return 3;
    }
    TSParser *parser=ts_parser_new();
    if (!ts_parser_set_language(parser,lang)) return 4;
    size_t n=fread(input,1,sizeof input,stdin);
    if (n%2 || ferror(stdin)) return 5;
    TSTree *tree=ts_parser_parse_string_encoding(parser,NULL,input,n,TSInputEncodingUTF16LE);
    if (!tree) return 6;
    TSQueryCursor *cur=ts_query_cursor_new();
    ts_query_cursor_set_match_limit(cur,4096);
    ts_query_cursor_exec(cur,q,ts_tree_root_node(tree));
    TSQueryMatch m;
    uint32_t index, size;
    for (unsigned i=0;i<50000 && ts_query_cursor_next_capture(cur,&m,&index);i++) {
        if (!accepts(q,m)) continue;
        TSQueryCapture c=m.captures[index];
        TSPoint a=ts_node_start_point(c.node), b=ts_node_end_point(c.node);
        const char *name=ts_query_capture_name_for_id(q,c.index,&size);
        printf("%u %u %u %u %.*s\n",a.row,a.column/2,b.row,b.column/2,(int)size,name);
    }
    ts_query_cursor_delete(cur);
    ts_tree_delete(tree);
    ts_parser_delete(parser);
    ts_query_delete(q);
    return 0;
}
