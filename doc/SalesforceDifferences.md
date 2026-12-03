# Differences From Salesforce Behaviour

This page records deliberate, known differences between what this grammar accepts
and what the Salesforce platform compiler accepts. These are intentional design
decisions, not defects; they are documented here so the behaviour is not
mistakenly "corrected", and so a parse result that differs from a platform
compile can be understood.

The grammar generally aims to match the platform. A difference is only kept where
accepting or rejecting something the platform does not buys a consumer a better
outcome than matching would — usually because a parse failure costs the whole
file, while a parse success lets a consumer report one targeted problem and carry
on analysing.

Each difference gets its own section below, recording what this grammar does, what
the platform does, why the difference is kept, its practical consequences, and the
API version the platform behaviour was verified on. The list is expected to grow as
differences surface; it does not claim to be complete.

## Annotation Parameter Comma Separator

This grammar accepts a comma between annotation parameters as well as the
whitespace the platform requires, so both of these parse without error:

```apex
@IsTest(SeeAllData=true IsParallel=false)
@IsTest(SeeAllData=true, IsParallel=false)
```

The separator is optional per pair, so a list mixing both forms parses too. A
leading comma, a doubled comma, and a trailing comma do not.

Salesforce separates annotation parameters by whitespace alone and rejects the
comma form outright. There is no version of Apex in which the comma is legal.

The difference is kept because the comma is the mistake developers actually make
here — it is what every other parameter list in the language looks like — and
because the platform compiler's own recovery from it is unusually destructive.
On a member-level annotation, jorje recovers by reading the line as a constructor
declaration, then emits eight or more cascading errors as the rest of the member
fails to fit that reading, and the remainder of the file is lost. Reproducing that
failure mode would mean a consumer reports a cascade of misleading errors instead
of the one real one, and analyses nothing further in the file.

Accepting the comma keeps the parse intact, so a consumer sees the whole file and
can report a single targeted error against the separator itself.

Practical consequences:
- A file using the comma form parses here but fails to deploy. Detecting it is a
  consumer's job, not the grammar's: this repo has no notion of individual
  annotations and does no semantic validation.
- `ElementValuePairsContext` therefore has to be read as a list of pairs that may
  or may not have commas between them. Its `COMMA` accessor reports the commas
  actually written, which is what a consumer needs to locate the error.
- Tooling that treats a successful parse as "this will deploy" will be wrong for
  this one construct.

This behaviour was verified on API 68.0 (Winter '27). Related issues: #146, and
apex-dev-tools/apex-ls#326 for the consumer-side diagnostic.

## LIKE Wildcard Escapes in SOQL String Literals

Salesforce accepts the `\_` and `\%` escapes in SOQL string values, for example
in a `LIKE` pattern:

```apex
List<Account> a = [SELECT Id FROM Account WHERE Name LIKE 'a\_b%'];
```

These escapes are invalid in ordinary Apex strings, and `StringLiteral` is the
one token used for both contexts, so the lexer still produces an
`InvalidStringLiteral` for `'a\_b%'`. The parser decides whether to report it
([#182](https://github.com/apex-dev-tools/apex-parser/issues/182)):

- Inside an inline SOQL query (any string position with a `soqlLiteral`
  ancestor), an `InvalidStringLiteral` whose only invalid escapes are `\_`
  and/or `\%` is not reported. One with any other invalid escape, such as
  `'a\q\_b'`, is reported as before.
- Standalone SOQL, parsed with `query()` and no Apex context, is treated the same
  way, since these are SOQL escapes.
- A bind expression inside a query (`:('a\_b')`) is Apex, so it is reported.
- Apex strings and SOSL strings (for example `WITH DIVISION = 'a\_b'`) are still
  reported.

Consumers that inspect token types will still see `InvalidStringLiteral` for
these values, even though no error is reported. The context check and the
per-context escape set live in the `reportInvalidString` helper in each target's
`ApexParser.g4`.

The platform has been confirmed to accept these escapes with `LIKE` in a
`WHERE` clause (API 68.0). The rule is applied at every inline SOQL string
position pending probes of other operators and positions (`FORMULA`,
`DISTANCE`, `DATASPACE`).

## Space Escapes in SOQL String Literals

The grammar accepts `\s` and `\S` space escapes in SOQL string values, including
inline queries in Apex:

```apex
List<Account> lower = [SELECT Id FROM Account WHERE Name = 'a\sb' LIMIT 1];
List<Account> upper = [SELECT Id FROM Account WHERE Name = 'a\Sb' LIMIT 1];
```

Salesforce accepts these escapes in ordinary Apex and multiline strings, but
rejects both query forms above with `Invalid Escape Character`. A query using the
standard `\n` escape compiles on the platform.

This difference is temporarily kept because a single lexer token, `StringLiteral`,
serves both Apex strings and SOQL string values. Its shared `EscapeSequence` must
accept the platform-valid Apex space escapes; the lexer does not distinguish
whether that token will be consumed in an Apex expression or a query. Matching
both contexts requires a separate SOQL escape policy rather than removing valid
Apex escapes from the shared rule. That work is tracked in
[#183](https://github.com/apex-dev-tools/apex-parser/issues/183).

Practical consequences:
- An inline query containing `\s` or `\S` parses without errors here but fails
  platform compilation and deployment.
- Consumers that require deployable queries must validate these query escapes
  separately until the contexts are distinguished. A successful parse alone does
  not establish that the query will compile on Salesforce.
- No runtime escape decoding is performed; token text retains the backslash and
  escape letter as written.

The platform rejection was verified on API 68.0 (Winter '27), using Tooling
`executeAnonymous`, as recorded in the
[PR #181 review](https://github.com/apex-dev-tools/apex-parser/pull/181#discussion_r4777343359).
The mirrored Java and TypeScript regressions pin the current parser acceptance
until #183 changes it.
