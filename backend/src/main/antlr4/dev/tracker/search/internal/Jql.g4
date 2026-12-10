// JQL, the P0 subset (decision 3, M5): =, !=, IN, NOT IN, IS [NOT] EMPTY, AND, OR, parentheses,
// ORDER BY, and functions such as currentUser(). This file is the specification of the syntax;
// which fields and values are valid is decided later, against the field registry.
grammar Jql;

query
    : clause? orderBy? EOF
    ;

// Alternatives listed first bind tighter: AND before OR, as in Jira.
clause
    : LPAREN clause RPAREN                                          # group
    | clause AND clause                                             # and
    | clause OR clause                                              # or
    | field op=(EQ | NEQ) operand                                   # compare
    | field NOT? IN LPAREN operand (COMMA operand)* RPAREN           # inList
    | field IS NOT? EMPTY                                           # empty
    ;

operand
    : WORD LPAREN (operand (COMMA operand)*)? RPAREN                # function
    | (WORD | STRING)                                               # value
    ;

field
    : WORD
    | STRING
    ;

orderBy
    : ORDER BY sortItem (COMMA sortItem)*
    ;

sortItem
    : field direction=(ASC | DESC)?
    ;

AND   : A N D ;
OR    : O R ;
NOT   : N O T ;
IN    : I N ;
IS    : I S ;
EMPTY : E M P T Y | N U L L ;
ORDER : O R D E R ;
BY    : B Y ;
ASC   : A S C ;
DESC  : D E S C ;

EQ     : '=' ;
NEQ    : '!=' ;
LPAREN : '(' ;
RPAREN : ')' ;
COMMA  : ',' ;

STRING : '"' ( ~["\\\r\n] | '\\' . )* '"'
       | '\'' ( ~['\\\r\n] | '\\' . )* '\''
       ;

// Unquoted words: names (Done, alice), keys (WEB-12), IDs. Values with spaces need quotes.
WORD : [a-zA-Z0-9_] [a-zA-Z0-9_.\-@]* ;

WS : [ \t\r\n]+ -> skip ;

// Anything else becomes a token the parser rejects with a positioned error.
UNEXPECTED : . ;

fragment A : [aA] ; fragment B : [bB] ; fragment C : [cC] ; fragment D : [dD] ; fragment E : [eE] ;
fragment I : [iI] ; fragment L : [lL] ; fragment M : [mM] ; fragment N : [nN] ; fragment O : [oO] ;
fragment P : [pP] ; fragment R : [rR] ; fragment S : [sS] ; fragment T : [tT] ; fragment U : [uU] ;
fragment Y : [yY] ;
