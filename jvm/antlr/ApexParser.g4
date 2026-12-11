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
 * action runs, and LT(-2) is the on-channel token before it. A LIKE pattern is
 * still a query string value, so it is checked for the space escape.
 */
private void reportLikeEscapeString(Token token) {
    Token previous = _input.LT(-2);
    if (previous != null && previous.getType() == LIKE) {
        reportSpaceEscape(token);
        return;
    }
    reportInvalidString(token);
}

/**
 * Reports a string token that uses the space escape (backslash s) as a SOQL or
 * SOSL string value. The escape is valid in an Apex string, so the lexer takes
 * it in a StringLiteral, but the platform rejects it where it checks the
 * escapes of a query string. Positions the platform does not check take the
 * token with no action.
 */
private void reportSpaceEscape(Token token) {
    if (hasSpaceEscape(token.getText())) reportInvalidString(token);
}

/**
 * True if the text of a string token holds the space escape. A backslash
 * always starts an escape in these tokens, so the character after one is
 * skipped, which keeps an escaped backslash followed by s from matching.
 */
private boolean hasSpaceEscape(String text) {
    for (int i = 0; i < text.length() - 1; i++) {
        if (text.charAt(i) != '\\') continue;
        char escaped = text.charAt(i + 1);
        if (escaped == 's' || escaped == 'S') return true;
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
private void reportMultilineStringInQuery(Token token) {
    notifyErrorListeners(token, "multiline string literal is not allowed in SOQL or SOSL", null);
}

/**
 * Reports a LineBreakStringLiteral (a single-quoted string holding a raw CR or
 * LF) used as an Apex string. The platform accepts the line break only in a
 * SOQL or SOSL string value, and those positions take the token with no
 * action. The token stays in the tree so parsing can continue past it.
 */
private void reportLineBreakString(Token token) {
    notifyErrorListeners(token, "line breaks are not allowed in string literals", null);
}

/**
 * Reports a raw CR or LF in the search string of a FIND '...' literal, which
 * the platform rejects. The string is part of the FindLiteral token, so it is
 * checked here. The token text starts with the bracket, the FIND keyword and
 * white space, which can hold a line break, so only the text from the opening
 * quote is checked.
 */
private void reportFindLineBreak(Token token) {
    String text = token.getText();
    int quote = text.indexOf('\'');
    if (text.indexOf('\n', quote) >= 0 || text.indexOf('\r', quote) >= 0) reportLineBreakString(token);
}

private String invalidStringMessage(Token token) {
    return "invalid string literal " + token.getText();
}
}

import BaseApexParser;
