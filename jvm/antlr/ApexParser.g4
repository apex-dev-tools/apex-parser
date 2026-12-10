parser grammar ApexParser;
options { tokenVocab = ApexLexer; }

@parser::members {
public void clearCache() { _interp.clearDFA(); }

private boolean isStandaloneQuery() {
    for (org.antlr.v4.runtime.RuleContext ctx = _ctx; ctx != null; ctx = ctx.parent) {
        if (ctx.getRuleIndex() == RULE_soqlLiteral) return false;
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
private void reportInvalidString(Token token) {
    notifyErrorListeners(token, invalidStringMessage(token), null);
}

/**
 * A LikeEscapeStringLiteral (a string using \_ or \%) in a SOQL value is valid
 * only as the pattern of a LIKE comparison, so it is reported unless the token
 * before it is LIKE. LT(-1) is the literal itself, already consumed when this
 * action runs, and LT(-2) is the on-channel token before it.
 */
private void reportLikeEscapeString(Token token) {
    Token previous = _input.LT(-2);
    if (previous != null && previous.getType() == LIKE) return;
    reportInvalidString(token);
}

/**
 * Reports a MultilineStringLiteral used as a SOQL or SOSL string value. The
 * platform accepts a multiline literal only as an Apex expression, which in a
 * query means inside a bind. The token stays in the tree so parsing can
 * continue past it.
 */
private void reportMultilineStringInQuery(Token token) {
    notifyErrorListeners(token, "multiline string literal is not allowed in SOQL or SOSL", null);
}

private String invalidStringMessage(Token token) {
    return "invalid string literal " + token.getText();
}
}

import BaseApexParser;
