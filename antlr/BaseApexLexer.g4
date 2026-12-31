/*
 [The "BSD licence"]
 Copyright (c) 2013 Terence Parr, Sam Harwell
 Copyright (c) 2025 Kevin Jones, Certinia Inc.
 All rights reserved.

 Redistribution and use in source and binary forms, with or without
 modification, are permitted provided that the following conditions
 are met:
 1. Redistributions of source code must retain the above copyright
    notice, this list of conditions and the following disclaimer.
 2. Redistributions in binary form must reproduce the above copyright
    notice, this list of conditions and the following disclaimer in the
    documentation and/or other materials provided with the distribution.
 3. The name of the author may not be used to endorse or promote products
    derived from this software without specific prior written permission.

 THIS SOFTWARE IS PROVIDED BY THE AUTHOR ``AS IS'' AND ANY EXPRESS OR
 IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES
 OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE DISCLAIMED.
 IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR ANY DIRECT, INDIRECT,
 INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT
 NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE,
 DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY
 THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF
 THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
*/

/**
 *  An Apexcode grammar derived from Java 1.7 grammar for ANTLR v4.
 *  Uses ANTLR v4's left-recursive expression notation.
 *
 *  @maintainer: Andrey Gavrikov
 *
 *  You can test with
 *
 *  $ antlr4 ApexGrammar.g4
 *  $ javac *.java
 *  $ grun Apexcode compilationUnit *.cls
 */
lexer grammar ApexLexer;

channels {
    WHITESPACE_CHANNEL,
    COMMENT_CHANNEL
}

// Keywords
ABSTRACT      : 'abstract';
AFTER         : 'after';
BEFORE        : 'before';
BREAK         : 'break';
CATCH         : 'catch';
CLASS         : 'class';
CONTINUE      : 'continue';
DELETE        : 'delete';
DO            : 'do';
ELSE          : 'else';
ENUM          : 'enum';
EXTENDS       : 'extends';
FINAL         : 'final';
FINALLY       : 'finally';
FOR           : 'for';
GET           : 'get';
GLOBAL	      : 'global';
IF            : 'if';
IMPLEMENTS    : 'implements';
INHERITED     : 'inherited';
INSERT        : 'insert';
INSTANCEOF    : 'instanceof';
INTERFACE     : 'interface';
MERGE         : 'merge';
NEW           : 'new';
NULL          : 'null';
ON            : 'on';
OVERRIDE      : 'override';
PRIVATE       : 'private';
PROTECTED     : 'protected';
PUBLIC        : 'public';
RETURN        : 'return';
SYSTEMRUNAS   : 'system.runas';
SET           : 'set';
SHARING       : 'sharing';
STATIC        : 'static';
SUPER         : 'super';
SWITCH        : 'switch';
TESTMETHOD    : 'testmethod';
THIS          : 'this';
THROW         : 'throw';
TRANSIENT     : 'transient';
TRIGGER       : 'trigger';
TRY           : 'try';
UNDELETE      : 'undelete';
UPDATE        : 'update';
UPSERT        : 'upsert';
VIRTUAL       : 'virtual';
VOID          : 'void';
WEBSERVICE    : 'webservice';
WHEN          : 'when';
WHILE         : 'while';
WITH          : 'with';
WITHOUT       : 'without';

// Apex generic types, Set is defined above for properties
LIST          : 'list';
MAP           : 'map';

// DML keywords
SYSTEM          : 'system';
USER            : 'user';

// Soql specific keywords
SELECT          : 'select';
COUNT           : 'count';
FROM            : 'from';
AS              : 'as';
USING           : 'using';
SCOPE           : 'scope';
WHERE           : 'where';
ORDER           : 'order';
BY              : 'by';
LIMIT           : 'limit';
SOQLAND         : 'and';
SOQLOR          : 'or';
NOT             : 'not';
AVG             : 'avg';
COUNT_DISTINCT  : 'count_distinct';
MIN             : 'min';
MAX             : 'max';
SUM             : 'sum';
TYPEOF          : 'typeof';
END             : 'end';
THEN            : 'then';
LIKE            : 'like';
IN              : 'in';
INCLUDES        : 'includes';
EXCLUDES        : 'excludes';
ASC             : 'asc';
DESC            : 'desc';
NULLS           : 'nulls';
FIRST           : 'first';
LAST            : 'last';
GROUP           : 'group';
ALL             : 'all';
ROWS            : 'rows';
VIEW            : 'view';
HAVING          : 'having';
ROLLUP          : 'rollup';
TOLABEL         : 'tolabel';
OFFSET          : 'offset';
OPTIONS         : 'options';
DATASPACE       : 'dataspace';
HONOR_EMPTY_STRINGS : 'honoremptystrings';
DATA            : 'data';
CATEGORY        : 'category';
AT              : 'at';
ABOVE           : 'above';
BELOW           : 'below';
ABOVE_OR_BELOW  : 'above_or_below';
SECURITY_ENFORCED : 'security_enforced';
SYSTEM_MODE     : 'system_mode';
USER_MODE       : 'user_mode';
REFERENCE       : 'reference';
CUBE            : 'cube';
FORMAT          : 'format';
TRACKING        : 'tracking';
VIEWSTAT        : 'viewstat';
CUSTOM          : 'custom';
STANDARD        : 'standard';
DISTANCE        : 'distance';
GEOLOCATION     : 'geolocation';
GROUPING        : 'grouping';
CONVERT_CURRENCY : 'convertcurrency'; // used in both SOQL and SOSL
FORMULA          : 'formula';

// SOQL Date functions
CALENDAR_MONTH      : 'calendar_month';
CALENDAR_QUARTER    : 'calendar_quarter';
CALENDAR_YEAR       : 'calendar_year';
DAY_IN_MONTH        : 'day_in_month';
DAY_IN_WEEK         : 'day_in_week';
DAY_IN_YEAR         : 'day_in_year';
DAY_ONLY            : 'day_only';
FISCAL_MONTH        : 'fiscal_month';
FISCAL_QUARTER      : 'fiscal_quarter';
FISCAL_YEAR         : 'fiscal_year';
HOUR_IN_DAY         : 'hour_in_day';
WEEK_IN_MONTH       : 'week_in_month';
WEEK_IN_YEAR        : 'week_in_year';
CONVERT_TIMEZONE    : 'converttimezone';

// SOQL Date formulas
YESTERDAY                 : 'yesterday';
TODAY                     : 'today';
TOMORROW                  : 'tomorrow';
LAST_WEEK                 : 'last_week';
THIS_WEEK                 : 'this_week';
NEXT_WEEK                 : 'next_week';
LAST_MONTH                : 'last_month';
THIS_MONTH                : 'this_month';
NEXT_MONTH                : 'next_month';
LAST_90_DAYS              : 'last_90_days';
NEXT_90_DAYS              : 'next_90_days';
LAST_N_DAYS_N             : 'last_n_days';
NEXT_N_DAYS_N             : 'next_n_days';
N_DAYS_AGO_N              : 'n_days_ago';
NEXT_N_WEEKS_N            : 'next_n_weeks';
LAST_N_WEEKS_N            : 'last_n_weeks';
N_WEEKS_AGO_N             : 'n_weeks_ago';
NEXT_N_MONTHS_N           : 'next_n_months';
LAST_N_MONTHS_N           : 'last_n_months';
N_MONTHS_AGO_N            : 'n_months_ago';
THIS_QUARTER              : 'this_quarter';
LAST_QUARTER              : 'last_quarter';
NEXT_QUARTER              : 'next_quarter';
NEXT_N_QUARTERS_N         : 'next_n_quarters';
LAST_N_QUARTERS_N         : 'last_n_quarters';
N_QUARTERS_AGO_N          : 'n_quarters_ago';
THIS_YEAR                 : 'this_year';
LAST_YEAR                 : 'last_year';
NEXT_YEAR                 : 'next_year';
NEXT_N_YEARS_N            : 'next_n_years';
LAST_N_YEARS_N            : 'last_n_years';
N_YEARS_AGO_N             : 'n_years_ago';
THIS_FISCAL_QUARTER       : 'this_fiscal_quarter';
LAST_FISCAL_QUARTER       : 'last_fiscal_quarter';
NEXT_FISCAL_QUARTER       : 'next_fiscal_quarter';
NEXT_N_FISCAL_QUARTERS_N  : 'next_n_fiscal_quarters';
LAST_N_FISCAL_QUARTERS_N  : 'last_n_fiscal_quarters';
N_FISCAL_QUARTERS_AGO_N   : 'n_fiscal_quarters_ago';
THIS_FISCAL_YEAR          : 'this_fiscal_year';
LAST_FISCAL_YEAR          : 'last_fiscal_year';
NEXT_FISCAL_YEAR          : 'next_fiscal_year';
NEXT_N_FISCAL_YEARS_N     : 'next_n_fiscal_years';
LAST_N_FISCAL_YEARS_N     : 'last_n_fiscal_years';
N_FISCAL_YEARS_AGO_N      : 'n_fiscal_years_ago';

// SOQL Date and Time literals
DateLiteral: Digit Digit Digit Digit '-' Digit Digit '-' Digit Digit;
TimeLiteral: Digit Digit ':' Digit Digit ':' Digit Digit ('.' Digit+ )? ('z' | (('+' | '-') Digit+ ( ':' Digit+)? ));
DateTimeLiteral: DateLiteral 't' TimeLiteral;

// SOQL Currency literal
// (NOTE: this is also a valid Identifier)
IntegralCurrencyLiteral: [a-z] [a-z] [a-z] Digit+;

// SOSL Keywords
FIND                      : 'find';
EMAIL                     : 'email';
NAME                      : 'name';
PHONE                     : 'phone';
SIDEBAR                   : 'sidebar';
FIELDS                    : 'fields';
METADATA                  : 'metadata';
PRICEBOOKID               : 'pricebookid';
NETWORK                   : 'network';
SNIPPET                   : 'snippet';
TARGET_LENGTH             : 'target_length';
DIVISION                  : 'division';
RETURNING                 : 'returning';
LISTVIEW                  : 'listview';
HIGHLIGHT                 : 'highlight';
SPELL_CORRECTION          : 'spell_correction';

/* The opening of the brace form of a SOSL query, which is the API format, up to the end of its
   search term. White space around the keyword is optional, as the search API takes FIND{acme}.
   The quote form used inline in Apex has no token of its own. Its opening is LBRACK
   and FIND, its search string is one of the single-quoted string tokens, and soslLiteral checks
   that string by position. */
FindLiteralAlt
    :   '[' WS? 'find' WS? '{' FindCharactersAlt? '}'
    ;

fragment
FindCharactersAlt
    :   FindCharacterAlt+
    ;

fragment
FindCharacterAlt
    :   ~[}\\]
    |   FindEscapeSequence
    ;

/* Used by the brace form only, which is the API format. The search API and Search.query accept a
   backslash before each of these characters there and reject the Apex escapes, the reverse of the
   quote form. */
fragment
FindEscapeSequence
    :   '\\' [+\-&|!(){}^"~*?:'\\]
    ;

// §3.10.1 Integer Literals

IntegerLiteral
    :   Digit Digit*
    ;

LongLiteral
    : Digit Digit* [l]
    ;

NumberLiteral
    :   Digit* '.' Digit Digit* [d]?
    ;

fragment
HexCharacter
    :   [0-9a-f]
    ;

fragment
Digit
    :   [0-9]
    ;

// §3.10.3 Boolean Literals

BooleanLiteral
    :   'true'
    |   'false'
    ;

// §3.10.5 String Literals

// ANTLR caches lexer steps only for characters up to 127, so for every other
// character in a string it works out again what each rule that still matches
// can do next. The loops below are written to keep that work small: they do not
// go through a fragment for an ordinary character, and enter one for an escape
// only after its backslash.

// Multi-line strings (Salesforce Summer '26).
// Body must start on a new line after the opening '''. The first newline is
// part of the token but conventionally stripped at runtime by the platform.
// The opening newline must be LF or CRLF. Bare CR remains valid in the body.
// Declared before StringLiteral so longest-match prefers '''...''' over the
// degenerate ''+'...'+'' fallback when a newline follows the opening.
// Backslashes must form a regular escape or a multiline-only line continuation.
// Tokens retain all source characters; runtime string decoding is not performed.
MultilineStringLiteral
    :   '\'\'\'' ('\r\n' | '\n') ( '\\' MultilineEscapeCharacter | '\'' | ~['\\] )*? '\'\'\''
    ;

// Salesforce strips trailing spaces/tabs before processing line continuations.
// Recognize them without altering token text. Body line endings include bare CR.
// The platform also accepts FF, VT, NEL, LS and PS after the backslash.
// ANTLR continues to advance line numbers on LF only, with no normalization.
// Keep CRLF explicit to document the composite line ending.
fragment
MultilineEscapeCharacter
    :   EscapeCharacter
    |   [ \t]* ('\r\n' | [\r\n\f\u000B\u0085\u2028\u2029])
    ;

// Any other triple-quoted literal, which is one that holds a backslash that
// starts neither a regular escape nor a line continuation. It is kept as a
// token so the parser can report it once without losing the surrounding tree.
// The rule takes a backslash with any one character. It has the same opening
// as MultilineStringLiteral, so a literal with no line break after the opening
// quotes is still not a token.
// Declared after MultilineStringLiteral: that rule matches the same span for
// any literal it takes, and the first declared wins, so a valid literal keeps
// its token type.
InvalidMultilineStringLiteral
    :   '\'\'\'' ('\r\n' | '\n') ( '\\' . | '\'' | ~['\\] )*? '\'\'\''
    ;

StringLiteral
    :   '\'' ( ~['\\\r\n] | '\\' EscapeCharacter )* '\''
    ;

// A single-quoted string that would be a StringLiteral except that it holds a
// raw CR or LF. The platform accepts that in a SOQL or SOSL string value and
// rejects it in an Apex string, and the lexer cannot tell where a string
// appears, so the token is named for its content and the parser decides by
// position. Declared after StringLiteral, which cannot match such a string.
LineBreakStringLiteral
    :   '\'' ( ~['\\] | '\\' EscapeCharacter )* '\''
    ;

// A single-quoted string that would be a StringLiteral except that it also uses
// the SOQL LIKE wildcard escapes \_ and/or \%. These are legal only in the
// pattern of a SOQL LIKE comparison, so as above the token is named for its
// content and the parser decides by position. It allows a raw line break, which
// the platform accepts in a LIKE pattern.
// Declared after StringLiteral and LineBreakStringLiteral and before
// InvalidStringLiteral: these can match the same span, and the first declared
// wins.
LikeEscapeStringLiteral
    :   '\'' ( ~['\\] | '\\' ( EscapeCharacter | [_%] ) )* '\''
    ;

// Any other single-quoted string, which is one that holds an escape none of the
// rules above know. It is kept as a token so the parser can report it by
// position without losing the surrounding tree. The rule takes a backslash with
// any one character, and any other character but a quote, so a quoted string
// always forms a token. That includes a raw CR or LF, alone or after a
// backslash, so this token can hold a line break as the two above can.
// Declared last: the rules above match the same span for any string they
// take, and the first declared wins, so those strings keep their token types.
InvalidStringLiteral
    :   '\'' ( '\\' . | ~['\\] )* '\''
    ;

// §3.10.6 Escape Sequences for Character and String Literals

// The part of an escape after its backslash.
fragment
EscapeCharacter
    :   [btnfrs"'\\]
    |   'u' HexCharacter HexCharacter HexCharacter HexCharacter
    ;

// §3.10.7 The Null Literal

NullLiteral
    :   NULL
    ;


// §3.11 Separators

LPAREN          : '(';
RPAREN          : ')';
LBRACE          : '{';
RBRACE          : '}';
LBRACK          : '[';
RBRACK          : ']';
SEMI            : ';';
COMMA           : ',';
DOT             : '.';

// §3.12 Operators

ASSIGN          : '=';
GT              : '>';
LT              : '<';
BANG            : '!';
TILDE           : '~';
QUESTIONDOT     : '?.';
QUESTION        : '?';
COLON           : ':';
EQUAL           : '==';
TRIPLEEQUAL     : '===';
NOTEQUAL        : '!=';
LESSANDGREATER  : '<>';
TRIPLENOTEQUAL  : '!==';
AND             : '&&';
OR              : '||';
COAL            : '??';
INC             : '++';
DEC             : '--';
ADD             : '+';
SUB             : '-';
MUL             : '*';
DIV             : '/';
BITAND          : '&';
BITOR           : '|';
CARET           : '^';
MAPTO           : '=>';

ADD_ASSIGN      : '+=';
SUB_ASSIGN      : '-=';
MUL_ASSIGN      : '*=';
DIV_ASSIGN      : '/=';
AND_ASSIGN      : '&=';
OR_ASSIGN       : '|=';
XOR_ASSIGN      : '^=';
LSHIFT_ASSIGN   : '<<=';
RSHIFT_ASSIGN   : '>>=';
URSHIFT_ASSIGN  : '>>>=';

//
// Additional symbols not defined in the lexical specification
//

ATSIGN : '@';


// §3.8 Identifiers (must appear after all keywords in the grammar)

Identifier
    :   JavaLetter JavaLetterOrDigit*
    ;

// Apex identifiers don't support non-ascii but we maintain Java rules here and post-validate
// so we can give better error messages
fragment
JavaLetter
    :   [a-z$_] // these are the "java letters" below 0xFF
    |   // covers all characters above 0xFF which are not a surrogate
        ~[\u0000-\u00FF\uD800-\uDBFF]
    |   // covers UTF-16 surrogate pairs encodings for U+10000 to U+10FFFF
        [\uD800-\uDBFF] [\uDC00-\uDFFF]
    ;

fragment
JavaLetterOrDigit
    :   [a-z0-9$_] // these are the "java letters or digits" below 0xFF
    |   // covers all characters above 0xFF which are not a surrogate
        ~[\u0000-\u00FF\uD800-\uDBFF]
    |   // covers UTF-16 surrogate pairs encodings for U+10000 to U+10FFFF
        [\uD800-\uDBFF] [\uDC00-\uDFFF]
    ;

//
// Whitespace and comments
//

// A form feed is not white space. Salesforce rejects one between tokens, so it
// is left to be a token recognition error. Inside a string or a comment it is
// part of that token.
WS  :  [ \t\r\n]+ -> channel(WHITESPACE_CHANNEL)
    ;

DOC_COMMENT
    :   '/**' .*? '*/' -> channel(COMMENT_CHANNEL)
    ;

COMMENT
    :   '/*' .*? '*/' -> channel(COMMENT_CHANNEL)
    ;

LINE_COMMENT
    :   '//' ~[\r\n]* -> channel(COMMENT_CHANNEL)
    ;
