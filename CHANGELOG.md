# apex-parser - Changelog

## 6.0.0 - 2026-12-31

### Upgrading from 5.x

Read [Handling Parse Errors and String Literals](doc/ConsumerGuide.md) before upgrading. These are the changes that can need a code change in a consumer, and the entries below give the detail.

- A string in the parse tree is now one of six tokens, `StringLiteral`, `MultilineStringLiteral`, `LineBreakStringLiteral`, `LikeEscapeStringLiteral`, `InvalidStringLiteral` and `InvalidMultilineStringLiteral`. Code that reads only `StringLiteral()` and `MultilineStringLiteral()` gets null for a string held as one of the other four
- The `FindLiteral` token and `SoslLiteralContext.FindLiteral()` are removed. The search string of an inline `[FIND '...']` is read from the string accessors on `SoslLiteralContext`
- Numeric token type IDs have shifted. Code that inlines or persists them needs updating
- Some source that parsed with no error is now reported, where Salesforce rejects it. Those entries are marked **(BREAKING)** or **(SOURCE BREAKING)**
- A bad string is reported through the parser's error listener and stays in the parse tree, so a parse has failed when a listener received an error and not when the tree is incomplete
- The text and position of some syntax errors have changed. Code that matches message text should check the `invalid string literal`, `line breaks are not allowed in string literals` and `token recognition error` entries

### Changes since 6.0.0-beta.1

- Move the detail on string literal, value list and form feed rules from the README to a new reference, [Syntax Rules the Parser Checks](doc/SyntaxRules.md). The README keeps the two rules a consumer needs and links to it. A link to one of the README sections that moved needs updating. No behaviour changes
- Lex strings that hold non-ASCII text about twice as fast as 6.0.0-beta.1 in both packages. They had become up to about 4.5 times slower than in 5.3.0. The rules for the string tokens are rewritten to do less work for each non-ASCII character. Tokens, errors and parse trees do not change ([#230](https://github.com/apex-dev-tools/apex-parser/issues/230))
  - Compared with 5.3.0, a single-quoted string of non-ASCII text still takes about twice as long to lex, and a `'''` literal about one and a half times as long. Strings of ASCII text are not affected
- Fix a misleading `line breaks are not allowed in string literals` error for a `'''` literal whose text starts on the opening line and runs over a line break ([#229](https://github.com/apex-dev-tools/apex-parser/issues/229))
  - Such a literal is still rejected with the syntax errors it gave in 5.3.0. Salesforce rejects it because it expects a line break directly after the opening `'''`
  - An escape in such a text is not reported either, since a backslash before the line break can be a line continuation. For a literal on one line, a bad escape is still reported with `invalid string literal <text>`
  - The line break can still be reported for an operand of a `merge` statement, or when the text holds an apostrophe
  - A raw line break in an ordinary Apex string is reported as before

### Changes

- A syntax error message no longer holds a raw CR, LF or tab. One in the source text a message quotes is written as `\r`, `\n` or `\t`, as ANTLR already does in its own parser messages ([#223](https://github.com/apex-dev-tools/apex-parser/issues/223))
  - In the npm package the lexer's `token recognition error at: ...` held the text as written, raw line breaks included, where the Java package escaped them. `ApexErrorListener` now escapes them before calling `apexSyntaxError`, so the two packages give the same message. This is the only message from an earlier release that changes. A plain antlr4 `ErrorListener` attached to the lexer still receives the raw text
  - `invalid string literal <text>`, which is new in this release, is escaped the same way in both packages. Its text can span lines for a `'''` literal or a query value with a raw line break. A `'''` literal with a bad escape gives `invalid string literal '''\nab\qc'''`
  - A message cannot tell a raw line break from a written `\n` escape. Code that takes a literal from a message should read the token from the parse tree
  - Other control characters, such as a form feed, are left as they are, which is what ANTLR does in its own messages
- **(SOURCE BREAKING)** Fix five smaller differences from Salesforce ([#213](https://github.com/apex-dev-tools/apex-parser/issues/213))
  - A form feed between tokens is no longer white space. Salesforce rejects it there, and it is now reported as a lexer error, `token recognition error`. A form feed inside a string or a comment is not affected
  - A parenthesised list of values is now reported unless it directly follows `IN`, `NOT IN`, `INCLUDES` or `EXCLUDES`. `WHERE Name = ('a')`, `WHERE Name LIKE ('a%')` and the list inside a list of `WHERE Name IN (('a'))` previously parsed with no error, and Salesforce rejects all three. The parser reports `a list of values is only allowed after IN, NOT IN, INCLUDES or EXCLUDES` at the opening parenthesis and the list stays in the parse tree
  - A parenthesised subquery is now reported unless it directly follows `IN` or `NOT IN`, with `a subquery is only allowed after IN or NOT IN`. `WHERE Id = (SELECT AccountId FROM Contact)` previously parsed with no error, and Salesforce rejects it. The subquery stays in the parse tree
  - The brace form of `FIND` no longer needs white space before the brace. `[FIND{acme} ...]` now parses with `soslLiteralAlt`, as the search API accepts it
  - A `'''` literal as the `FORMULA` argument or the `SET OPTIONS` `dataspace` value is now reported with `multiline string literal is not allowed in SOQL or SOSL`, as at the other query string positions, and the rest of the query is parsed. It previously gave a generic syntax error. `WhereFieldExpressionContext` and `QueryOptionContext` gain the two multiline accessors
- **(BREAKING)** Keep a `'''` multiline literal that holds an invalid escape as a new `InvalidMultilineStringLiteral` token, and report it once ([#211](https://github.com/apex-dev-tools/apex-parser/issues/211))
  - Such a literal matched no token. Its text was lexed in pieces, with `token recognition error` in the worst case, and the rest of the file could be lost
  - As an Apex string the parser reports `invalid string literal <text>` at the literal. Salesforce rejects it there for the escape. As a SOQL or SOSL string value it is reported with `multiline string literal is not allowed in SOQL or SOSL`, as a `MultilineStringLiteral` is
  - For these literals `MultilineStringLiteral()` returns null, and the text is read from `InvalidMultilineStringLiteral()`. A `MultilineStringLiteral` is still a literal that Salesforce accepts in Apex
  - A literal with no LF or CRLF after its opening quotes is still neither token
  - Numeric token type IDs after the new lexer rule have shifted
  - See [Reading string literals](doc/ConsumerGuide.md#reading-string-literals) for how to handle this token alongside the other string tokens
- **(BREAKING)** Accept a comment before the search string of an inline `[FIND '...']`, as Salesforce does when it compiles a class. The `FindLiteral` token is removed to allow this ([#212](https://github.com/apex-dev-tools/apex-parser/issues/212))
  - The opening is now the `[` and `FIND` tokens followed by one of the string tokens, so white space and comments can sit between them. `[FIND /* c */ 'acme' ...]` was previously a syntax error, `missing ':'`
  - `SoslLiteralContext.FindLiteral()` no longer exists. Read the search string from the string accessors on `SoslLiteralContext`, as at any other string position. The token text is the string alone and no longer starts at the `[`
  - The rules for the string have not changed. A rejected escape is reported with `invalid string literal <text>` and a raw CR or LF with `line breaks are not allowed in string literals`. The error is now at the string token and not at the `[`, so its column has moved
  - A `StringLiteral` can be the token at a reported search string, because the space escape is valid in Apex and rejected here
  - A `'''` literal as the search string is one `MultilineStringLiteral`, reported with `multiline string literal is not allowed in SOQL or SOSL`. Salesforce rejects it there and accepts it inside a bind
  - Numeric token type IDs after the removed lexer rule have shifted
  - The brace form, `FindLiteralAlt`, is unchanged
  - Anonymous Apex on Salesforce rejects a comment in this position. The parser follows what a class does
  - See [Where strings appear](doc/ConsumerGuide.md#where-strings-appear) for reading the search string
- Fix a single-quoted string that holds both an invalid escape and a raw CR or LF matching no token. The lexer reported `token recognition error` for it and the rest of the file could be lost ([#210](https://github.com/apex-dev-tools/apex-parser/issues/210))
  - Such a string is now one `InvalidStringLiteral`, so that token can hold a raw line break. A backslash directly before the line break counts as the invalid escape
  - As an Apex string it is reported with `line breaks are not allowed in string literals`, which is what Salesforce reports. As a SOQL or SOSL string value it is reported with `invalid string literal <text>`. As the `DISTANCE` unit or a `WITH METADATA` or `WITH NETWORK` value it is accepted with no error, as any other `InvalidStringLiteral` is
  - A `LikeEscapeStringLiteral` that holds a raw line break is now reported the same way as an Apex string, with the line break message. It was reported with `invalid string literal <text>`
  - A `'''` literal with an invalid escape was affected too. It is now one token, as described under #211 above
- **(SOURCE BREAKING)** Check the escapes in the search string of an inline `[FIND '...']` as Salesforce does ([#201](https://github.com/apex-dev-tools/apex-parser/issues/201))
  - The Apex escapes, such as `\n` and `\u0041`, are now accepted in the search string. They were previously a syntax error, `missing ':'`
  - A backslash before a SOSL reserved character, such as `\?` or `\-`, is now reported with `invalid string literal <text>`, as are the space escape and the `LIKE` escapes. Salesforce rejects all of these. The reserved character escapes previously parsed with no error
  - The search string is now kept in the tree whatever escapes it holds, and one error is reported for it. The tree no longer holds a `boundExpression` in place of a search string with a rejected escape
  - White space between `FIND` and the string is now optional, as in `[FIND'acme']`
  - The brace form, `FindLiteralAlt`, is unchanged
- Fix `ApexSyntaxError.message` being `undefined` in the npm package. The error thrown by `createParser(source, true)`, or by `ThrowingErrorListener`, now carries the syntax error text in `message`, in `String(error)` and in the first line of `stack`. `line` and `column` were already correct ([#207](https://github.com/apex-dev-tools/apex-parser/issues/207))
- Add [Handling Parse Errors and String Literals](doc/ConsumerGuide.md), a guide for consumers on how to tell that a parse has failed and how to read the six string literal tokens from the tree. Read it before upgrading if your code calls `StringLiteral()` ([#202](https://github.com/apex-dev-tools/apex-parser/issues/202))
- Accept multiline string line continuations, including spaces or tabs between the backslash and LF, CRLF, bare CR, FF, VT, U+0085, U+2028, or U+2029 ([#175](https://github.com/apex-dev-tools/apex-parser/issues/175)). Raw token/parse-tree text and existing source positions are preserved; runtime string decoding and newline suppression are not performed.
- Accept `\s` and `\S` space escapes in ordinary and multiline strings, including end-of-line space preservation in multiline literals.
  - As a SOQL or SOSL string value the escape is reported as an invalid string literal, matching Salesforce. The token stays in the parse tree as a `StringLiteral` ([#183](https://github.com/apex-dev-tools/apex-parser/issues/183))
- **(SOURCE BREAKING)** Require LF or CRLF immediately after opening triple quotes, matching Salesforce. Bare-CR openings previously accepted by the parser are now rejected. Bare CR within multiline bodies and continuations remains supported ([#181](https://github.com/apex-dev-tools/apex-parser/pull/181))
- **(BREAKING)** Keep malformed single-quoted strings as a new `InvalidStringLiteral` token, accepted at every Apex, SOQL and SOSL string position ([#177](https://github.com/apex-dev-tools/apex-parser/pull/177))
  - At those positions `StringLiteral()` can return null; the text is available from `InvalidStringLiteral()`
  - Numeric token type IDs after the new lexer rule have shifted. Consumers that switch on `StringLiteral`, or that inline or persist token IDs, need updating
  - See [Reading string literals](doc/ConsumerGuide.md#reading-string-literals) for how to handle this token alongside the other string tokens
- Report invalid string literals as syntax errors again, through the parser's error listener at the offending token, while keeping the parse tree past the bad literal ([#185](https://github.com/apex-dev-tools/apex-parser/pull/185), fixes [#184](https://github.com/apex-dev-tools/apex-parser/issues/184))
  - Not reported as the `DISTANCE` unit or as a SOSL `WITH METADATA` or `WITH NETWORK` value. Salesforce does no escape checking at these positions when it compiles a query, so the token is accepted with no error and stays in the tree as an `InvalidStringLiteral` ([#193](https://github.com/apex-dev-tools/apex-parser/issues/193))
- **(BREAKING)** Accept the SOQL `LIKE` wildcard escapes `\_` and `\%` in the pattern of a `LIKE` comparison, matching Salesforce ([#182](https://github.com/apex-dev-tools/apex-parser/issues/182))
  - A single-quoted string that uses these escapes, and is otherwise valid, is a new `LikeEscapeStringLiteral` token. It is accepted with no error as the value directly after `LIKE`, and reported as an invalid string literal at the other string positions, where Salesforce also rejects it
  - For these strings `StringLiteral()` returns null; the text is available from `LikeEscapeStringLiteral()`
  - Numeric token type IDs after the new lexer rule have shifted
  - See [Reading string literals](doc/ConsumerGuide.md#reading-string-literals) for how to handle this token alongside the other string tokens
- **(BREAKING)** Report a raw line break in an Apex string literal, matching Salesforce ([#191](https://github.com/apex-dev-tools/apex-parser/issues/191))
  - A single-quoted string that holds a raw CR or LF is a new `LineBreakStringLiteral` token. As an Apex string, and in the search string of a `FIND '...'` literal, the parser reports one syntax error at it, `line breaks are not allowed in string literals`, and keeps the parse tree. These strings previously parsed with no error
  - As a SOQL or SOSL string value it is accepted with no error, as Salesforce accepts a raw line break there. For these strings `StringLiteral()` returns null; the text is available from `LineBreakStringLiteral()`
  - Numeric token type IDs after the new lexer rule have shifted
  - See [Reading string literals](doc/ConsumerGuide.md#reading-string-literals) for how to handle this token alongside the other string tokens
- **(SOURCE BREAKING)** Report a multiline string literal used as a SOQL or SOSL string value, matching Salesforce ([#192](https://github.com/apex-dev-tools/apex-parser/issues/192))
  - The token stays in the parse tree and the parser reports one syntax error at it, `multiline string literal is not allowed in SOQL or SOSL`. These queries previously parsed with no error
  - A multiline literal inside a bind, in an Apex expression or as a `switch` `when` value is unaffected

## 5.3.0 - 2026-10-16

- Support the SOQL `SET OPTIONS` clause at the end of a query ([#165](https://github.com/apex-dev-tools/apex-parser/issues/165)), see [`doc/soql-set-options.md`](doc/soql-set-options.md) for the evidence behind the rules
  - Standalone SOQL accepts a literal option list, e.g. `SELECT Id FROM Account SET OPTIONS (dataspace='default', honorEmptyStrings=true)`, or a whole-clause bind such as `SET OPTIONS :opts`
  - Inline Apex SOQL accepts only the bind form, which is parsed with the existing `boundExpression` rule so ordinary Apex expressions are traversed as usual. Literal lists failed live compilation inline, so they are rejected there
  - `SET OPTIONS` is not accepted in subqueries
  - New `OPTIONS`, `DATASPACE` and `HONOR_EMPTY_STRINGS` lexer tokens; all three are also accepted as identifiers (`id`/`anyId`), so existing code using them as names is unaffected
  - Type and execution-context checks on the bound value are left to consumers
- Add lexer and parser test coverage for CRLF and bare CR line endings inside multi-line string literals
- Add `SECURITY.md` describing how to report vulnerabilities privately through GitHub

## 5.2.0 - 2026-08-21

- Tighten the annotation grammar to reject constructs that are inherited from Java but are not legal Apex
  - **(SOURCE BREAKING)** `ElementValueArrayInitializerContext` is no longer generated, `AnnotationContext.qualifiedName()` becomes `id()`, and `ElementValueContext` exposes only `literal()`. Tree-walking consumers referencing these need updating. This ships as a minor version, not a major one; grammar changes of this kind are routine here and major bumps are reserved for build-environment or large-scale changes
  - `annotation` matches `id` in place of `qualifiedName`; `@Schema.AuraEnabled` is now a syntax error, matching the platform (`Unexpected token '.'`). Apex has no user-defined annotations, so a namespace-qualified form has never been legal
  - `elementValue` matches `literal` in place of `expression`, so a bare identifier value such as `@AuraEnabled(cacheable=foo)` is now a syntax error, as it is on the platform
  - Nested annotations and array initialiser values (`label={'a','b'}`) are no longer accepted, and the `elementValueArrayInitializer` rule is removed. `elementValue` is now non-recursive
  - The optional `COMMA` separator between annotation parameters is deliberately kept, and is now documented in the grammar as the one exception. The platform separates parameters by whitespace alone, but rejecting the comma form at parse time reproduces the platform compiler's own failure mode, where a member-level annotation is recovered as a constructor declaration and the rest of the file is lost to cascading errors
  - Values the platform rejects for type reasons, such as `@AuraEnabled(cacheable=0)` and `cacheable=null`, still parse. That is intended, so a consumer can diagnose the value precisely instead of losing the file to a syntax error
  - Add annotation parameter test coverage to both the maven and npm targets
- Add [`doc/SalesforceDifferences.md`](doc/SalesforceDifferences.md), recording deliberate differences between what this grammar accepts and what the Salesforce platform compiler accepts, so they are not mistakenly "corrected" later. The first entry is the annotation parameter comma separator above
- Support the SOSL `WITH SPELL_CORRECTION = { true | false }` clause, e.g. `[FIND :term IN ALL FIELDS RETURNING Account WITH SPELL_CORRECTION = false]`; an Apex bind variable (`:expr`) is also accepted in place of the literal
- Support the SOSL `WITH HIGHLIGHT` clause, e.g. `[FIND 'salesforce' IN ALL FIELDS RETURNING Account(Name, Description) WITH HIGHLIGHT]`
- New `HIGHLIGHT` and `SPELL_CORRECTION` lexer tokens; both are also accepted as identifiers (`id`/`anyId`), so existing code using them as names is unaffected
- Fix the `dataCategoryName` grammar rule so parenthesized SOQL data category lists close with `RPAREN`; previously, valid multi-category `WITH DATA CATEGORY` filters failed to parse
- Fix `WITH DATA CATEGORY` filters with more than one selection. `filteringExpression` joined selections with the `AND` token, which is the Java `&&` operator, not the SOQL `and` keyword. In SOSL this was a parse error; in SOQL the trailing selections were silently left unconsumed

## 5.1.0 - 2026-07-03

- Allow functions in `GROUP BY` clause of SOQL queries
- Support Apex bind variables (`:expr`) in SOSL `WITH DIVISION` clause
- Support fully-qualified enum values in switch `when` clauses, e.g. `when MyClass.MyEnum.VALUE`
  - `whenLiteral` now matches `qualifiedName` in place of `id`, so bare enum values like `when VALUE` now parse as `WhenLiteral > qualifiedName > id` rather than `WhenLiteral > id` (AST shape change for tree-walking consumers)
- Support multi-line string literals (Salesforce Summer '26), e.g. `String json = '''<NL>{...}<NL>''';`
  - New `MultilineStringLiteral` token, accepted alongside `StringLiteral` in literal/SOQL/SOSL contexts.
  - Body must start on a new line after the opening `'''`, matching platform behaviour. Malformed forms like `'''abc'''` continue to lex as legacy `StringLiteral` tokens (`''`, `'abc'`, `''`); apex-ls consumes this pattern to surface a targeted diagnostic (apex-ls#443).
- Support the SOQL `FORMULA()` function in `WHERE` clauses, e.g. `WHERE FORMULA('...') = true`; use in any other clause (e.g. `HAVING FORMULA(...)`) reports a syntax error.
- Fix `npm run check` failing with `ERR_REQUIRE_ESM` on Node 20+ by switching the script from `require()` to dynamic `import()` (the package is `"type": "module"`).
- Update npm package build output to publish separate ESM, CommonJS, browser, and TypeScript declaration artifacts through the package `exports` map.

## 5.0.0 - 2026-04-21

## General

- **(BREAKING)** Updated to ANTLR runtime `4.13.2`, using the ANTLR tool to generate both target languages.

- Enabled `caseInsensitive` option for lexers (added in ANTLR 4.10).
  - As a result, `CaseInsensitiveInputStream` is deprecated and should no longer be required.

- Added `ApexParserFactory` class to create parsers, token streams, and lexers.
  - Primarily for TS to avoid directly creating `antlr4` class instances.
  - In Java, it still requires passing a `CharStream` or `CommonTokenStream` to create parsers.

- Added abstract class `ApexErrorListener`:
  - Implement method `apexSyntaxError(line, column, message)` to avoid antlr specific types.

- Added support for parsing Anonymous Apex via `anonymousUnit` (.apex files) and `anonymousBlock` parser rules.

- Re-ordered `memberDeclaration` alternate rules to de-prioritise field declarations due to its `typeDef` rule.

### Java

- Added `Check.run` to programmatically run syntax check operation on a path.

### TypeScript/NPM

- **(BREAKING)** Migrated from `antlr4ts` to official `antlr4` runtime package.
  - Some lesser used methods are missing in the type definitions, refer to the [antlr4 Javascript code](https://github.com/antlr/antlr4/tree/dev/runtime/JavaScript/src/antlr4) if you need to cast types.
  - Generated `Listener`/`Visitor` interfaces are now abstract classes.
    - Introduced `Base` classes to extend instead, following pattern of Java classes of the same name. Change:
      - `implements ApexParserListener` to `extends ApexParserBaseListener`
      - `implements ApexParserVisitor<T>` to `extends ApexParserBaseVisitor<T>`
  - Parser rule contexts now have `_list()` methods for multi rules.
    - A rule `expr*` generates `expr_list()` and `expr(number)`.
    - By contrast Java would have overloads of `expr()`/`expr(int)` returning list or value.

- **(BREAKING)** Updated to ES Module format. Node 20/22, TypeScript 5.9 support `require(esm)`.
  - Increased min node version to 20.
  - `antlr4` has to be patched to fix module resolution of the type declaration files.
    - The patch is applied to a bundled version of the package.
    - For reference it is also published under `patches/*`.

- **(BREAKING)** Re-exported antlr classes `CommonTokenStream` and `ParseTreeWalker` removed.
  - Added type aliases like `ApexTokenStream`, `ApexParseTree`, and more to use with listener/visitor/walker.
  - For the walker, use `ApexParseTreeWalker.DEFAULT`. Same instance but typed for `ApexParserListener` and `ApexParseTree`.
  - It should no longer be required to depend on `antlr4` package directly.
    - Can still add the package as a dependency, but remember to match the version `apex-parser` uses.

- `CaseInsensitiveInputStream` (deprecated) type now extends `CharStream` and can be constructed from `string`.
  - Constructor passing in `CharStream` retained to match Java version.

- Removed `node-dir` dependency - replaced with node fs api.

## 4.4.0 - 2024-12-14

- Support `TimeLiteral` for `Time` fields, e.g. `WHERE TimeField__c = 01:00:00.000Z` for SOQL queries

## 4.3.1 - 2024-11-12

- Fix Lexer support for uppercase Hex
- Fix parser `whenValue` to support type refs

## 4.3.0 - 2024-09-26

- Add `convertCurrency` and `FORMAT` SOQL/SOSL functions
- Support nested functions in `FORMAT`
- Support aliases on SOSL functions

## 4.2.0 - 2024-09-02

- Add support for multiple nested SOQL sub queries
- Add support for `GROUPING` in SOQL query
- Add support for `toLabel` in SOSL query

## 4.1.0 - 2024-05-12

- Allow WITH USER_MODE or SYSTEM_MODE on SOSL queries

## 4.0.0 - 2024-03-28

- Correct trigger body parsing to allow member declarations
- Add support for TYPEOF in SOQL subqueries
- Change com.nawforce.apexparser packages to io.github.apexdevtools.apexparser

## 3.6.0 - 2024-02-15

- Add null coalesce operator and expression

## 3.5.0 - 2023-10-15

- Correct do-while to require block rather than statement

## 3.4.0 - 2023-08-22

- Support +/- sequences on numeric literals in switch 'when' expressions

## 3.3.0 - 2023-04-30

- Update to ANTLR 4.9.1

## 3.2.0 - 2023-01-24

- Adds user/system mode on DML and within SOQL queries

## 3.1.0 - 2022-11-17

- Adds DISTANCE and GEOLOCATION literals for SOQL.
- Removes support for modulus operator to match apex.
- Use of `void.class` no longer causes syntax error.
- Now supports newer Date literals from API 55.

## 3.0.0 - 2022-06-14

- Initial github release.
