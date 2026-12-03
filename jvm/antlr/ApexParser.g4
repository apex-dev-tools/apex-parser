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
 * Reports an InvalidStringLiteral token (a single-quoted string with a bad
 * escape) as a syntax error. The token stays in the tree so parsing can
 * continue past it. All string positions route through here, so escape
 * policies that depend on context (inline SOQL vs Apex) can be decided here.
 */
private void reportInvalidString(Token token) {
    notifyErrorListeners(token, invalidStringMessage(token), null);
}

private String invalidStringMessage(Token token) {
    return "invalid string literal " + token.getText();
}
}

import BaseApexParser;
