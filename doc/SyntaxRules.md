# Syntax Rules the Parser Checks

This page is a reference for what the parser accepts and what it reports, at the points where the rule Salesforce applies is not obvious. Most of it is about string literals, where the rule depends on where the string sits.

It sits beside two other pages. [Handling Parse Errors and String Literals](ConsumerGuide.md) shows how to tell that a parse has failed and how to read the string tokens from the tree. [Differences From Salesforce Behaviour](SalesforceDifferences.md) records where the parser deliberately does not match the platform.

## String literals

A string is one of six tokens. The lexer cannot tell where a string appears, so each token is named for what the string contains and the parser decides by position whether it is allowed there. [The six tokens](ConsumerGuide.md#the-six-tokens) has a table of them and [Where strings appear](ConsumerGuide.md#where-strings-appear) lists the contexts that carry them.

When a string is "reported" below, the parser sends one syntax error to its error listeners, at the line and column where the string starts, and keeps the token in the parse tree. The source around it is parsed as normal. `<text>` in a message is the whole token with its quotes, and a raw CR, LF or tab in it is written as `\r`, `\n` or `\t`.

### Invalid escapes

A single-quoted string with an invalid escape sequence, such as `'\q'` or `'\u00'`, is lexed as one `InvalidStringLiteral` token instead of failing in the lexer. It is reported at every Apex, SOQL and SOSL string position with `invalid string literal <text>`, apart from the [positions that are not escape checked](#positions-that-are-not-escape-checked).

The string can also hold a raw CR or LF, and a backslash directly before one counts as an invalid escape. It is still one `InvalidStringLiteral`. As an Apex string the parser then reports `line breaks are not allowed in string literals` in place of `invalid string literal <text>`, since that is what Salesforce reports. As a SOQL or SOSL string value, where a line break is allowed, the report is `invalid string literal <text>` as usual.

### Positions that are not escape checked

No error is reported for the escapes of a string at the `DISTANCE` unit or at the SOSL `WITH METADATA` and `WITH NETWORK` values. Salesforce takes the string as written at these positions and does no escape checking when it compiles the query, so the parser accepts the literal with no error. The token is still an `InvalidStringLiteral` or a `LikeEscapeStringLiteral` in the tree, for a consumer that wants to flag it. No valid value at these positions contains a backslash, so such a query fails when it runs.

### SOQL LIKE escapes

A single-quoted string that uses the SOQL `LIKE` wildcard escapes `\_` or `\%`, and is otherwise valid, is lexed as one `LikeEscapeStringLiteral` token. Salesforce accepts these escapes only in the pattern of a `LIKE` comparison.

- As the value directly after `LIKE`, for example `WHERE Name LIKE 'a\_b%'`, it is accepted with no error.
- At the other Apex, SOQL and SOSL string positions it is reported in the same way as an invalid escape. Salesforce rejects it at these positions too.
- The positions that are not escape checked are the exception, as they are for an invalid escape.

A string that also holds an invalid escape, such as `'a\q\_b'`, is an `InvalidStringLiteral`.

### Space escapes in SOQL and SOSL

The `\s` and `\S` space escapes are valid in an Apex string, so a string that uses them is a `StringLiteral`. Salesforce rejects them where it checks the escapes of a SOQL or SOSL string value. The parser follows this at a comparison value in a `WHERE` or `HAVING` condition, including a `LIKE` pattern, at `FORMULA`, at the `SET OPTIONS` `dataspace` value, and at the SOSL `WITH DIVISION` and `WITH PRICEBOOKID` values. At those positions the string is reported in the same way as an invalid escape. The token type does not change, so it is still a `StringLiteral`.

Inside a bind, such as `WHERE Name = :('a\sb')`, the string is an Apex expression and is accepted. The positions that are not escape checked accept it too.

Because the token type does not change here, the error is the only sign that the string was rejected. See [Carrying on after errors](ConsumerGuide.md#carrying-on-after-errors).

### Raw line breaks

A single-quoted string that holds a raw CR or LF, and is otherwise valid, is lexed as one `LineBreakStringLiteral` token. Salesforce accepts a raw line break in a SOQL or SOSL string value and rejects it in an Apex string.

- As a SOQL or SOSL string value, for example a `WHERE` comparison value, it is accepted with no error.
- As an Apex string, which includes a `switch` `when` value, an annotation value and a string inside a query bind, it is reported with `line breaks are not allowed in string literals`.
- The search string of a `FIND '...'` literal is the one query string value where Salesforce rejects a raw line break, and the parser reports the same error at the token. Its escapes are covered under [The FIND search string](#the-find-search-string).

This leaves `StringLiteral` as a string that Salesforce accepts in Apex. A string that holds a line break and a `LIKE` escape is a `LikeEscapeStringLiteral`, and one that holds a line break and an invalid escape is an `InvalidStringLiteral`. As an Apex string either is reported with the same line break error.

Only CR and LF count as a line break here. Salesforce treats the other Unicode line terminators as ordinary characters in a string.

This token is unrelated to the triple-quoted `MultilineStringLiteral` described next.

### Multiline string literals

Triple-quoted multiline literals require LF or CRLF immediately after the opening quotes. Within the body, a backslash followed by optional spaces or tabs and then LF, CRLF, bare CR, FF, VT, U+0085, U+2028 or U+2029 is accepted as a multiline continuation, including repeated continuations. This follows live API 68.0 probes and Salesforce's [Multiline String Usage documentation](https://developer.salesforce.com/docs/platform/apex-dev/references/apex-dev/langcon-apex-primitives.html).

Token and parse tree text retain the delimiters, backslashes and physical line endings exactly as written. The parser does not decode runtime string values or suppress newlines. Source positions follow the existing ANTLR behaviour, where LF advances the line number (including within CRLF) and a bare CR only advances the column.

Continuations are specific to multiline literals. Both ordinary and multiline literals accept the `\s` and `\S` space escapes. A bare CR is accepted in the body, but a bare CR opening is rejected to match Salesforce.

Salesforce does not accept a multiline literal as a SOQL or SOSL string value. The positions are a comparison value in a SOQL or SOSL condition, the `FORMULA` argument, the `DISTANCE` unit, the `SET OPTIONS` `dataspace` value, the `FIND` search string, and the SOSL `WITH DIVISION`, `WITH NETWORK`, `WITH PRICEBOOKID` and `WITH METADATA` values. At those positions the literal is reported with `multiline string literal is not allowed in SOQL or SOSL`. Inside a bind, such as `WHERE Name = :('''...''')`, the literal is an Apex expression and is accepted.

A backslash in a multiline literal has to start one of the Apex escapes or a line continuation. Salesforce rejects any other, such as `\q`, `\_` or a truncated `\u00`, with the error it gives for an ordinary string. Such a literal is lexed as one `InvalidMultilineStringLiteral` token, so that the tree around it is kept. As an Apex string it is reported with `invalid string literal <text>`. At the query positions above it is reported with `multiline string literal is not allowed in SOQL or SOSL`, as for any multiline literal.

The opening is the same for both tokens, so a literal with no LF or CRLF after its opening quotes is neither. It is read as separate single-quoted strings and is reported with generic syntax errors. [The six tokens](ConsumerGuide.md#the-six-tokens) describes what is and is not reported for one.

### The FIND search string

The search string of an inline `[FIND '...']` is one of the single-quoted string tokens, and it follows the `[` and `FIND` tokens. Salesforce reads the string much as it does a SOQL or SOSL string value. The Apex escapes `\b`, `\t`, `\n`, `\f`, `\r`, `\"`, `\'`, `\\` and `\uXXXX` are accepted. Any other escape is rejected when the query is compiled, which includes the space escape, the `LIKE` escapes and a backslash before a SOSL reserved character such as `\?` or `\-`. A raw CR or LF is rejected as well, which the other query string values allow.

The parser follows this. The string keeps the token type its contents give it, and it is reported with `invalid string literal <text>` for a rejected escape or `line breaks are not allowed in string literals` for a raw CR or LF. The token type alone does not say whether the string was accepted, because a `StringLiteral` can hold the space escape. A `'''` literal, which is either of the two multiline tokens, is reported with `multiline string literal is not allowed in SOQL or SOSL`. The clauses after the string are parsed as normal.

White space and comments can sit between the bracket, `FIND` and the string, as in `[FIND /* c */ 'acme' ...]`. A class written this way compiles on Salesforce. Anonymous Apex rejects a comment in this position, and the parser follows what a class does.

The brace form that the API uses, `FIND {...}`, is a single token, `FindLiteralAlt`, which holds the bracket, the keyword and the search term. It has the opposite rule for escapes. There a backslash before a SOSL reserved character is accepted and the Apex escapes are not, which is what the search API does. The README shows how to parse this form under [SOSL FIND quoting](../README.md#sosl-find-quoting).

## Value lists in a query condition

Salesforce accepts a parenthesised list of values directly after `IN`, `NOT IN`, `INCLUDES` and `EXCLUDES` only. A list after any other comparison operator, as in `WHERE Name = ('a')` or `WHERE Name LIKE ('a%')`, is rejected, and so is a list inside a list, as in `WHERE Name IN (('a'))`. Such a list stays in the parse tree and the parser reports one syntax error at its opening parenthesis, `a list of values is only allowed after IN, NOT IN, INCLUDES or EXCLUDES`. The rest of the query is parsed as normal.

A parenthesised subquery is handled the same way. Salesforce accepts one directly after `IN` and `NOT IN` only, so a subquery after any other operator, as in `WHERE Id = (SELECT AccountId FROM Contact)`, or inside a list, is reported with `a subquery is only allowed after IN or NOT IN`.

## Form feed characters

Salesforce rejects a form feed between tokens, so the lexer does not take one as white space. The lexer gives a `token recognition error` for it, and the source around it is still parsed. A form feed inside a string or a comment is part of that token.
