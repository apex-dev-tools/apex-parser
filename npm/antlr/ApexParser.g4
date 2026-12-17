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
 * when it compiles, so those positions take the tokens with no action.
 */
private reportInvalidString(token: Token): void {
    this.notifyErrorListeners(this.invalidStringMessage(token), token, undefined);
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
 * query means inside a bind. The token stays in the tree so parsing can
 * continue past it.
 */
private reportMultilineStringInQuery(token: Token): void {
    this.notifyErrorListeners("multiline string literal is not allowed in SOQL or SOSL", token, undefined);
}

/**
 * Reports a LineBreakStringLiteral (a single-quoted string holding a raw CR or
 * LF) used as an Apex string. The platform accepts the line break only in a
 * SOQL or SOSL string value, and those positions take the token with no
 * action. The token stays in the tree so parsing can continue past it.
 */
private reportLineBreakString(token: Token): void {
    this.notifyErrorListeners("line breaks are not allowed in string literals", token, undefined);
}

/**
 * Reports a raw CR or LF in the search string of a FIND '...' literal, which
 * the platform rejects. The string is part of the FindLiteral token, so it is
 * checked here. The token text starts with the bracket, the FIND keyword and
 * white space, which can hold a line break, so only the text from the opening
 * quote is checked.
 */
private reportFindLineBreak(token: Token): void {
    const text = token.text;
    if (/[\r\n]/.test(text.substring(text.indexOf("'")))) this.reportLineBreakString(token);
}

private invalidStringMessage(token: Token): string {
    return "invalid string literal " + token.text;
}
}

import BaseApexParser;
