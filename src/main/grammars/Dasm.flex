// JFlex lexer for dasm sources. Line-oriented: whatever starts in column 0 is a label,
// the first word after leading whitespace is a mnemonic, directive or macro call, the rest are operands.
// Syntax checked against the dasm sources (src/main.c parse(), src/exp.c eval(), src/globals.c Ops[]).
package org.dasm.lexer;

import com.intellij.lexer.FlexLexer;
import com.intellij.psi.tree.IElementType;

import static com.intellij.psi.TokenType.BAD_CHARACTER;
import static com.intellij.psi.TokenType.WHITE_SPACE;
import static org.dasm.psi.DasmTypes.*;

%%

%public
%class _DasmLexer
%implements FlexLexer
%function advance
%type IElementType
%unicode

EOL_CHAR=\r\n|\r|\n
WS=[ \t\f]+
LINE_COMMENT=";"[^\r\n]*
// C-style comment, possibly spanning lines; the closing "*/" is optional so an unterminated comment runs to EOF.
BLOCK_COMMENT="/*" ([^*] | "*"+ [^*/])* ("*"+ "/")?

NAME_CHAR=[A-Za-z0-9_@.]
SYMBOL=[A-Za-z_@] {NAME_CHAR}*
LOCAL=\. [A-Za-z0-9_@] {NAME_CHAR}*
DOLLAR=[A-Za-z0-9_]+ \$
// mnemonic / directive / macro name: optional leading dot, optional ".ext" (dc.b, seg.u, lda.w)
OP_WORD=\.? [A-Za-z_] [A-Za-z0-9_]* (\. [A-Za-z0-9]+)?

HEX=\$ [0-9A-Fa-f]+ | 0 [xX] [0-9A-Fa-f]+
BIN=% [01]+
DEC=[0-9]+
CHAR=' [^\r\n]
STRING=\" [^\"\r\n]* \"?
MACRO_ARG=\{ [0-9]+ \}

%state OP_START, AFTER_LABEL, OPERANDS, HEX_DATA

%%

<YYINITIAL> {
  {EOL_CHAR}          { return EOL; }
  {WS}                { yybegin(OP_START); return WHITE_SPACE; }
  {LINE_COMMENT}      { return COMMENT; }
  {BLOCK_COMMENT}     { return COMMENT; }
  {DOLLAR}            { yybegin(AFTER_LABEL); return DOLLAR_LABEL; }
  {LOCAL}             { yybegin(AFTER_LABEL); return LOCAL_LABEL; }
  {SYMBOL}            { yybegin(AFTER_LABEL); return LABEL; }
  "..." | ".." | "."  { yybegin(AFTER_LABEL); return IDENTIFIER; }
  [^]                 { yypushback(1); yybegin(OPERANDS); }
}

<AFTER_LABEL> {
  {EOL_CHAR}          { yybegin(YYINITIAL); return EOL; }
  {WS}                { yybegin(OP_START); return WHITE_SPACE; }
  ":"                 { return COLON; }
  "="                 { yybegin(OPERANDS); return EQ; }
  {LINE_COMMENT}      { return COMMENT; }
  {BLOCK_COMMENT}     { return COMMENT; }
  [^]                 { yypushback(1); yybegin(OPERANDS); }
}

<OP_START> {
  {EOL_CHAR}          { yybegin(YYINITIAL); return EOL; }
  {WS}                { return WHITE_SPACE; }
  {LINE_COMMENT}      { return COMMENT; }
  {BLOCK_COMMENT}     { return COMMENT; }
  "="                 { yybegin(OPERANDS); return EQ; }
  {OP_WORD}           { IElementType type = DasmKeywords.classify(yytext());
                        yybegin(DasmKeywords.isHexDirective(yytext()) ? HEX_DATA : OPERANDS);
                        return type; }
  [^]                 { yypushback(1); yybegin(OPERANDS); }
}

<OPERANDS> {
  {EOL_CHAR}          { yybegin(YYINITIAL); return EOL; }
  {WS}                { return WHITE_SPACE; }
  {LINE_COMMENT}      { return COMMENT; }
  {BLOCK_COMMENT}     { return COMMENT; }
  {MACRO_ARG}         { return MACRO_ARG; }
  {STRING}            { return STRING; }
  {CHAR}              { return CHAR; }
  {HEX} | {BIN} | {DEC} { return NUMBER; }
  {DOLLAR}            { return DOLLAR_LABEL; }
  {LOCAL}             { return LOCAL_LABEL; }
  "..." | ".." | "."  { return IDENTIFIER; }
  {SYMBOL}            { return IDENTIFIER; }
  "#"                 { return HASH; }
  ","                 { return COMMA; }
  "("                 { return LPAREN; }
  ")"                 { return RPAREN; }
  "["                 { return LBRACKET; }
  "]"                 { return RBRACKET; }
  "<<" | ">>" | "<=" | ">=" | "==" | "!=" | "&&" | "||"
                      { return OPERATOR; }
  [<>+\-*/%&|\^~!?=]  { return OPERATOR; }
  [^]                 { return BAD_CHARACTER; }
}

// HEX directive: raw hex digit groups without "$" (e.g. "HEX 1A45 45 13254F").
<HEX_DATA> {
  {EOL_CHAR}          { yybegin(YYINITIAL); return EOL; }
  {WS}                { return WHITE_SPACE; }
  {LINE_COMMENT}      { return COMMENT; }
  {BLOCK_COMMENT}     { return COMMENT; }
  [0-9A-Fa-f]+        { return NUMBER; }
  [^]                 { yypushback(1); yybegin(OPERANDS); }
}
