parser grammar ApexParser;
options { tokenVocab = ApexLexer; }

@parser::members {
private isStandaloneQuery(): boolean {
    for (let ctx: ParserRuleContext | null | undefined = this._ctx; ctx != null; ctx = ctx.parentCtx) {
        if (ctx instanceof SoqlLiteralContext) return false;
    }
    return true;
}

/**
 * Reports a string token as a syntax error. That is an InvalidStringLiteral (a
 * single-quoted string with a bad escape) or a LikeEscapeStringLiteral at a
 * position where it is not valid. The token stays in the tree so parsing can
 * continue past it. Neither is reported as the DISTANCE unit or as a SOSL WITH
 * METADATA or WITH NETWORK value, where the platform does no escape checking
 * when it compiles, so those positions take the tokens with no action. It is
 * also used for an InvalidMultilineStringLiteral as an Apex string, the only
 * place a triple-quoted literal is allowed.
 */
private reportInvalidString(token: Token): void {
    this.notifyErrorListeners(this.invalidStringMessage(token), token, undefined);
}

/**
 * Reports an InvalidStringLiteral or a LikeEscapeStringLiteral used as an Apex
 * string. Either token can hold a raw CR or LF as well as the escape that is
 * not valid in Apex, and the platform then reports the line break and not the
 * escape, so that is done here. In a SOQL or SOSL string value the line break
 * is allowed and the escape is what the platform reports, so those positions
 * use reportInvalidString. The text of a malformed triple-quoted literal is not
 * reported for its line break, so there the escape is reported.
 */
private reportInvalidApexString(token: Token): void {
    if (/[\r\n]/.test(token.text) && !this.isMalformedMultilineText(token)) this.reportLineBreakString(token);
    else this.reportInvalidString(token);
}

/**
 * A LikeEscapeStringLiteral (a string using \_ or \%) in a SOQL value is valid
 * only as the pattern of a LIKE comparison, so it is reported unless the token
 * before it is LIKE. LT(-1) is the literal itself, already consumed when this
 * action runs, and LT(-2) is the on-channel token before it. A LIKE pattern is
 * still a query string value, so it is checked for the space escape.
 */
private reportLikeEscapeString(token: Token): void {
    const previous = this._input.LT(-2);
    if (previous != null && previous.type === ApexParser.LIKE) {
        this.reportSpaceEscape(token);
        return;
    }
    this.reportInvalidString(token);
}

/**
 * Reports a parenthesised list of values where the platform does not take one.
 * It accepts a list directly after IN, NOT IN, INCLUDES and EXCLUDES only, so
 * a list after any other operator is reported, and so is a list inside an
 * accepted list. The list stays in the tree so parsing can continue past it.
 */
private reportValueListOperator(): void {
    if (this.isRejectedParenthesisedValue(true)) {
        this.notifyErrorListeners("a list of values is only allowed after IN, NOT IN, INCLUDES or EXCLUDES", this._input.LT(1), undefined);
    }
}

/**
 * Reports a parenthesised subquery where the platform does not take one. It
 * accepts a subquery directly after IN and NOT IN only, so one after any other
 * operator is reported, and so is one inside an accepted list. The subquery
 * stays in the tree so parsing can continue past it.
 */
private reportSubQueryOperator(): void {
    if (this.isRejectedParenthesisedValue(false)) {
        this.notifyErrorListeners("a subquery is only allowed after IN or NOT IN", this._input.LT(1), undefined);
    }
}

/**
 * True if the list or subquery about to be parsed as a value is one the
 * platform rejects and no list around it has been reported. This runs before
 * the opening parenthesis is consumed, when the current context is the value
 * that will hold it, LT(-1) is the on-channel token before the parenthesis and
 * LT(1) is the parenthesis. A value inside a reported list is left alone, so
 * there is one error for each outermost rejected list or subquery.
 */
private isRejectedParenthesisedValue(isList: boolean): boolean {
    const enclosing = this._ctx.parentCtx;
    if (!(enclosing instanceof ValueListContext)) {
        const operator = this._input.LT(-1);
        if (isList) return !this.takesValueList(operator);
        return operator == null || operator.type !== ApexParser.IN;
    }
    // Two or more lists deep, so a list around this value is reported.
    if (enclosing.parentCtx?.parentCtx instanceof ValueListContext) return false;
    // Inside a list that is not in a list itself, which is reported unless
    // it follows a list operator.
    return this.takesValueList(this.onChannelTokenBefore(enclosing.start));
}

private takesValueList(operator: Token | null): boolean {
    if (operator == null) return false;
    return operator.type === ApexParser.IN || operator.type === ApexParser.INCLUDES || operator.type === ApexParser.EXCLUDES;
}

private onChannelTokenBefore(token: Token): Token | null {
    for (let i = token.tokenIndex - 1; i >= 0; i--) {
        const previous = this._input.get(i);
        if (previous.channel === Token.DEFAULT_CHANNEL) return previous;
    }
    return null;
}

/**
 * Reports a string token that uses the space escape (backslash s) as a SOQL or
 * SOSL string value. The escape is valid in an Apex string, so the lexer takes
 * it in a StringLiteral, but the platform rejects it where it checks the
 * escapes of a query string. Positions the platform does not check take the
 * token with no action.
 */
private reportSpaceEscape(token: Token): void {
    if (this.hasSpaceEscape(token.text)) this.reportInvalidString(token);
}

/**
 * True if the text of a string token holds the space escape. A backslash
 * always starts an escape in these tokens, so the character after one is
 * skipped, which keeps an escaped backslash followed by s from matching.
 */
private hasSpaceEscape(text: string): boolean {
    for (let i = 0; i < text.length - 1; i++) {
        if (text.charAt(i) !== "\\") continue;
        const escaped = text.charAt(i + 1);
        if (escaped === "s" || escaped === "S") return true;
        i++;
    }
    return false;
}

/**
 * Reports a MultilineStringLiteral used as a SOQL or SOSL string value. The
 * platform accepts a multiline literal only as an Apex expression, which in a
 * query means inside a bind. An InvalidMultilineStringLiteral is reported the
 * same way, since the literal is rejected here whatever it holds. The token
 * stays in the tree so parsing can continue past it.
 */
private reportMultilineStringInQuery(token: Token): void {
    this.notifyErrorListeners("multiline string literal is not allowed in SOQL or SOSL", token, undefined);
}

/**
 * Reports a single-quoted string holding a raw CR or LF that is used as an
 * Apex string. That is a LineBreakStringLiteral, or an InvalidStringLiteral or
 * LikeEscapeStringLiteral with a line break in it. It is also used for the
 * search string of a FIND, where the platform rejects the line break too. The
 * platform accepts it in the other SOQL and SOSL string values, and those
 * positions do not report it. The token stays in the tree so parsing can
 * continue past it. The text of a malformed triple-quoted literal is left
 * alone, since a line break is what that literal needs.
 */
private reportLineBreakString(token: Token): void {
    if (this.isMalformedMultilineText(token)) return;
    this.notifyErrorListeners("line breaks are not allowed in string literals", token, undefined);
}

/**
 * True if a single-quoted string token is the text of a triple-quoted literal
 * with no line break after its opening quotes. Such a literal is not one token.
 * It is read as an empty string, then its text as a string that starts at the
 * third quote, so the token directly before this one is the empty string with
 * nothing between them. The parser has then already reported a syntax error,
 * except in a merge statement, which is the one rule that takes two expressions
 * in a row. There the two strings can be its operands with no other error, so
 * this is false and the line break is reported.
 */
private isMalformedMultilineText(token: Token): boolean {
    if (token.tokenIndex < 1) return false;
    const previous = this._input.get(token.tokenIndex - 1);
    return previous.type === ApexParser.StringLiteral
        && previous.text === "''"
        && previous.stop + 1 === token.start
        && !this.startsMergeOperand(token);
}

/**
 * True if a token starts an operand of a merge statement. This runs while the
 * literal is the current context, so it looks out through the contexts that
 * start at the same token.
 */
private startsMergeOperand(token: Token): boolean {
    for (let ctx: ParserRuleContext | null | undefined = this._ctx; ctx != null && ctx.start === token; ctx = ctx.parentCtx) {
        if (ctx.parentCtx instanceof MergeStatementContext) return true;
    }
    return false;
}

/**
 * Checks the search string of a FIND '...' literal, which is any of the
 * single-quoted string tokens. The platform reads it as a query string value,
 * with one difference. It rejects a raw CR or LF, and it rejects any escape
 * other than the Apex ones, which leaves out the space escape, the LIKE
 * escapes and a backslash before a SOSL reserved character. The token type
 * does not settle this, since a StringLiteral can hold the space escape, so
 * the text is checked. One error is reported, and a line break takes
 * precedence as it does on the platform.
 */
private reportFindString(token: Token): void {
    const text = token.text;
    if (/[\r\n]/.test(text)) this.reportLineBreakString(token);
    else if (this.hasInvalidFindEscape(text)) this.reportInvalidString(token);
}

/**
 * True if the text of a FIND search string token holds an escape the platform
 * rejects. A backslash always starts an escape in these tokens, so the
 * character after one is always part of the escape. The lexer is case
 * insensitive, as the platform is here.
 */
private hasInvalidFindEscape(literal: string): boolean {
    for (let i = 0; i < literal.length - 1; i++) {
        if (literal.charAt(i) !== "\\") continue;
        const escaped = literal.charAt(++i).toLowerCase();
        if ("btnfr\"'\\".indexOf(escaped) >= 0) continue;
        if (escaped === "u" && /^[0-9a-fA-F]{4}/.test(literal.substring(i + 1))) continue;
        return true;
    }
    return false;
}

/**
 * The message for a string token reported as invalid. It ends with the token
 * text, which can hold a raw CR, LF or tab. Those are written as the escapes
 * \r, \n and \t, which is how ANTLR shows token text in its own messages,
 * so a line break in the token does not split the message.
 */
private invalidStringMessage(token: Token): string {
    return "invalid string literal " + this.escapeWhiteSpace(token.text);
}

private escapeWhiteSpace(text: string): string {
    return text.replace(/\n/g, "\\n").replace(/\r/g, "\\r").replace(/\t/g, "\\t");
}
}

import BaseApexParser;
