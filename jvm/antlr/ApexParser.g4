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
 * when it compiles, so those positions take the tokens with no action. It is
 * also used for an InvalidMultilineStringLiteral as an Apex string, the only
 * place a triple-quoted literal is allowed.
 */
private void reportInvalidString(Token token) {
    notifyErrorListeners(token, invalidStringMessage(token), null);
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
private void reportInvalidApexString(Token token) {
    String text = token.getText();
    boolean hasLineBreak = text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0;
    if (hasLineBreak && !isMalformedMultilineText(token)) reportLineBreakString(token);
    else reportInvalidString(token);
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
 * Reports a parenthesised list of values where the platform does not take one.
 * It accepts a list directly after IN, NOT IN, INCLUDES and EXCLUDES only, so
 * a list after any other operator is reported, and so is a list inside an
 * accepted list. The list stays in the tree so parsing can continue past it.
 */
private void reportValueListOperator() {
    if (isRejectedParenthesisedValue(true)) {
        notifyErrorListeners(_input.LT(1), "a list of values is only allowed after IN, NOT IN, INCLUDES or EXCLUDES", null);
    }
}

/**
 * Reports a parenthesised subquery where the platform does not take one. It
 * accepts a subquery directly after IN and NOT IN only, so one after any other
 * operator is reported, and so is one inside an accepted list. The subquery
 * stays in the tree so parsing can continue past it.
 */
private void reportSubQueryOperator() {
    if (isRejectedParenthesisedValue(false)) {
        notifyErrorListeners(_input.LT(1), "a subquery is only allowed after IN or NOT IN", null);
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
private boolean isRejectedParenthesisedValue(boolean isList) {
    ParserRuleContext enclosing = _ctx.getParent();
    if (!(enclosing instanceof ValueListContext)) {
        Token operator = _input.LT(-1);
        if (isList) return !takesValueList(operator);
        return operator == null || operator.getType() != IN;
    }
    // Two or more lists deep, so a list around this value is reported.
    if (enclosing.getParent() != null && enclosing.getParent().getParent() instanceof ValueListContext) return false;
    // Inside a list that is not in a list itself, which is reported unless
    // it follows a list operator.
    return takesValueList(onChannelTokenBefore(enclosing.getStart()));
}

private boolean takesValueList(Token operator) {
    if (operator == null) return false;
    int type = operator.getType();
    return type == IN || type == INCLUDES || type == EXCLUDES;
}

private Token onChannelTokenBefore(Token token) {
    for (int i = token.getTokenIndex() - 1; i >= 0; i--) {
        Token previous = _input.get(i);
        if (previous.getChannel() == Token.DEFAULT_CHANNEL) return previous;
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
 * query means inside a bind. An InvalidMultilineStringLiteral is reported the
 * same way, since the literal is rejected here whatever it holds. The token
 * stays in the tree so parsing can continue past it.
 */
private void reportMultilineStringInQuery(Token token) {
    notifyErrorListeners(token, "multiline string literal is not allowed in SOQL or SOSL", null);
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
private void reportLineBreakString(Token token) {
    if (isMalformedMultilineText(token)) return;
    notifyErrorListeners(token, "line breaks are not allowed in string literals", null);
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
private boolean isMalformedMultilineText(Token token) {
    if (token.getTokenIndex() < 1) return false;
    Token previous = _input.get(token.getTokenIndex() - 1);
    return previous.getType() == StringLiteral
        && previous.getText().equals("''")
        && previous.getStopIndex() + 1 == token.getStartIndex()
        && !startsMergeOperand(token);
}

/**
 * True if a token starts an operand of a merge statement. This runs while the
 * literal is the current context, so it looks out through the contexts that
 * start at the same token.
 */
private boolean startsMergeOperand(Token token) {
    for (ParserRuleContext ctx = _ctx; ctx != null && ctx.getStart() == token; ctx = ctx.getParent()) {
        if (ctx.getParent() instanceof MergeStatementContext) return true;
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
private void reportFindString(Token token) {
    String text = token.getText();
    if (text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) reportLineBreakString(token);
    else if (hasInvalidFindEscape(text)) reportInvalidString(token);
}

/**
 * True if the text of a FIND search string token holds an escape the platform
 * rejects. A backslash always starts an escape in these tokens, so the
 * character after one is always part of the escape. The lexer is case
 * insensitive, as the platform is here.
 */
private boolean hasInvalidFindEscape(String literal) {
    for (int i = 0; i < literal.length() - 1; i++) {
        if (literal.charAt(i) != '\\') continue;
        char escaped = Character.toLowerCase(literal.charAt(++i));
        if ("btnfr\"'\\".indexOf(escaped) >= 0) continue;
        if (escaped == 'u' && isHex4(literal, i + 1)) continue;
        return true;
    }
    return false;
}

private boolean isHex4(String text, int from) {
    if (from + 4 > text.length()) return false;
    for (int i = from; i < from + 4; i++) {
        char c = Character.toLowerCase(text.charAt(i));
        if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
    }
    return true;
}

/**
 * The message for a string token reported as invalid. It ends with the token
 * text, which can hold a raw CR, LF or tab. Those are written as the escapes
 * \r, \n and \t, which is how ANTLR shows token text in its own messages,
 * so a line break in the token does not split the message.
 */
private String invalidStringMessage(Token token) {
    return "invalid string literal " + escapeWhiteSpace(token.getText());
}

private String escapeWhiteSpace(String text) {
    return text.replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
}
}

import BaseApexParser;
