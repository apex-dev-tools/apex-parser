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
    if (isSoqlStringContext() && hasOnlyAllowedEscapes(token.getText(), "_%")) return;
    notifyErrorListeners(token, invalidStringMessage(token), null);
}

/**
 * True when the string being parsed is a SOQL value: inside an inline
 * [SELECT ...] literal, or inside a query parsed directly with query()
 * (standalone SOQL). A bind expression is Apex, so the nearest of
 * boundExpression / soqlLiteral decides.
 */
private boolean isSoqlStringContext() {
    for (org.antlr.v4.runtime.RuleContext ctx = _ctx; ctx != null; ctx = ctx.parent) {
        int rule = ctx.getRuleIndex();
        if (rule == RULE_boundExpression) return false;
        if (rule == RULE_soqlLiteral) return true;
        if (ctx.parent == null) return rule == RULE_query;
    }
    return false;
}

/**
 * True when every escape in a single-quoted literal is either one the
 * lexer's EscapeSequence accepts or a backslash followed by a character in
 * extra. Context-specific escape sets (#182, #183) are expressed through extra.
 */
private static boolean hasOnlyAllowedEscapes(String text, String extra) {
    for (int i = 1; i < text.length() - 1; i++) {
        if (text.charAt(i) != '\\') continue;
        char c = text.charAt(++i);
        if (c == 'u') {
            if (i + 5 > text.length() || !text.substring(i + 1, i + 5).matches("[0-9a-fA-F]{4}")) return false;
            i += 4;
        } else if ("btnfrs\"'\\".indexOf(c) < 0 && extra.indexOf(c) < 0) {
            return false;
        }
    }
    return true;
}

private String invalidStringMessage(Token token) {
    return "invalid string literal " + token.getText();
}
}

import BaseApexParser;
