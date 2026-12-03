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
 * Reports an InvalidStringLiteral token (a single-quoted string with a bad
 * escape) as a syntax error. The token stays in the tree so parsing can
 * continue past it. All string positions route through here, so escape
 * policies that depend on context (inline SOQL vs Apex) can be decided here.
 */
private reportInvalidString(token: Token): void {
    this.notifyErrorListeners(this.invalidStringMessage(token), token, undefined);
}

private invalidStringMessage(token: Token): string {
    return "invalid string literal " + token.text;
}
}

import BaseApexParser;
