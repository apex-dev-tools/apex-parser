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
    if (this.isSoqlStringContext() && this.hasOnlyAllowedEscapes(token.text, "_%")) return;
    this.notifyErrorListeners(this.invalidStringMessage(token), token, undefined);
}

/**
 * True when the string being parsed is a SOQL value: inside an inline
 * [SELECT ...] literal, or inside a query parsed directly with query()
 * (standalone SOQL). A bind expression is Apex, so the nearest of
 * boundExpression / soqlLiteral decides.
 */
private isSoqlStringContext(): boolean {
    let ctx: ParserRuleContext | null | undefined = this._ctx;
    for (; ctx != null; ctx = ctx.parentCtx) {
        if (ctx instanceof BoundExpressionContext) return false;
        if (ctx instanceof SoqlLiteralContext) return true;
        if (ctx.parentCtx == null) return ctx instanceof QueryContext;
    }
    return false;
}

/**
 * True when every escape in a single-quoted literal is either one the
 * lexer's EscapeSequence accepts or a backslash followed by a character in
 * extra. Context-specific escape sets (#182, #183) are expressed through extra.
 */
private hasOnlyAllowedEscapes(text: string, extra: string): boolean {
    for (let i = 1; i < text.length - 1; i++) {
        if (text[i] !== "\\") continue;
        const c = text[++i];
        if (c === "u") {
            if (!/^[0-9a-fA-F]{4}$/.test(text.substring(i + 1, i + 5))) return false;
            i += 4;
        } else if ("btnfrs\"'\\".indexOf(c) < 0 && extra.indexOf(c) < 0) {
            return false;
        }
    }
    return true;
}

private invalidStringMessage(token: Token): string {
    return "invalid string literal " + token.text;
}
}

import BaseApexParser;
