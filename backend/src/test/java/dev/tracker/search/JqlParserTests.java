package dev.tracker.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class JqlParserTests {

    @Test
    void emptyQueryMeansEverything() {
        Jql.Query query = JqlParser.parse("   ");

        assertThat(query.where()).isNull();
        assertThat(query.orderBy()).isEmpty();
    }

    @Test
    void comparisonWithUnquotedAndQuotedValues() {
        var where = (Jql.And) JqlParser.parse("project = WEB AND status != \"In Progress\"").where();

        var first = (Jql.Compare) where.clauses().get(0);
        assertThat(first.field().name()).isEqualTo("project");
        assertThat(first.negated()).isFalse();
        assertThat(((Jql.Value) first.value()).text()).isEqualTo("WEB");

        var second = (Jql.Compare) where.clauses().get(1);
        assertThat(second.negated()).isTrue();
        assertThat(((Jql.Value) second.value()).text()).isEqualTo("In Progress");
        assertThat(((Jql.Value) second.value()).quoted()).isTrue();
        assertThat(second.position()).isEqualTo(new Jql.Position(1, 19));
    }

    @Test
    void andBindsTighterThanOr() {
        var where = JqlParser.parse("a = 1 OR b = 2 AND c = 3").where();

        assertThat(where).isInstanceOf(Jql.Or.class);
        var or = (Jql.Or) where;
        assertThat(or.clauses().get(0)).isInstanceOf(Jql.Compare.class);
        assertThat(or.clauses().get(1)).isInstanceOf(Jql.And.class);
    }

    @Test
    void parenthesesOverridePrecedence() {
        var where = (Jql.And) JqlParser.parse("(a = 1 OR b = 2) AND c = 3").where();

        assertThat(where.clauses().get(0)).isInstanceOf(Jql.Or.class);
    }

    @Test
    void chainsFlattenIntoOneNode() {
        var where = (Jql.And) JqlParser.parse("a = 1 AND b = 2 AND c = 3 AND d = 4").where();

        assertThat(where.clauses()).hasSize(4);
    }

    @Test
    void inAndNotInLists() {
        var in = (Jql.InList) JqlParser.parse("status IN (\"To Do\", Done)").where();
        var notIn = (Jql.InList) JqlParser.parse("priority not in (High,Low)").where();

        assertThat(in.negated()).isFalse();
        assertThat(in.values()).extracting(v -> ((Jql.Value) v).text()).containsExactly("To Do", "Done");
        assertThat(notIn.negated()).isTrue();
        assertThat(notIn.values()).hasSize(2);
    }

    @Test
    void emptyChecks() {
        var empty = (Jql.Empty) JqlParser.parse("assignee IS EMPTY").where();
        var notEmpty = (Jql.Empty) JqlParser.parse("resolution is not null").where();

        assertThat(empty.negated()).isFalse();
        assertThat(notEmpty.negated()).isTrue();
    }

    @Test
    void functionsWithAndWithoutArguments() {
        var compare = (Jql.Compare) JqlParser.parse("assignee = currentUser()").where();
        var fn = (Jql.Function) compare.value();

        assertThat(fn.name()).isEqualTo("currentUser");
        assertThat(fn.arguments()).isEmpty();
        var withArgs = (Jql.Function) ((Jql.InList) JqlParser.parse("assignee in (membersOf(\"web team\"))").where())
                .values().getFirst();
        assertThat(((Jql.Value) withArgs.arguments().getFirst()).text()).isEqualTo("web team");
    }

    @Test
    void orderByWithDirections() {
        var query = JqlParser.parse("project = WEB ORDER BY priority DESC, created");

        assertThat(query.orderBy()).extracting(s -> s.field().name()).containsExactly("priority", "created");
        assertThat(query.orderBy()).extracting(Jql.Sort::descending).containsExactly(true, false);
        assertThat(JqlParser.parse("order by key").where()).isNull();
    }

    @Test
    void keywordsAreCaseInsensitiveAndKeysAreWords() {
        var where = (Jql.And) JqlParser.parse("key = WEB-12 and parent = web-3").where();

        assertThat(((Jql.Value) ((Jql.Compare) where.clauses().get(0)).value()).text()).isEqualTo("WEB-12");
    }

    @Test
    void quotedFieldNamesAndEscapes() {
        var compare = (Jql.Compare) JqlParser.parse("\"story points\" = 'it\\'s'").where();

        assertThat(compare.field().name()).isEqualTo("story points");
        assertThat(((Jql.Value) compare.value()).text()).isEqualTo("it's");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "project =                  | the end of the query | 10",
        "project = WEB AND          | the end of the query | 18",
        "status = Done OR OR x = 1  | 'OR'                 | 18",
        "status IN (Done            | the end of the query | 16",
        "status IN ()               | ')'                  | 12",
        "assignee IS                | the end of the query | 12",
        "project = WEB ORDER BY     | the end of the query | 23",
        "project == WEB             | '='                  | 10",
        "status ~ Done              | '~'                  | 8",
        "(project = WEB             | the end of the query | 15",
        "project = WEB)             | ')'                  | 14",
        "= Done                     | '='                  | 1",
    })
    void syntaxErrorsSayWhatAndWhere(String query, String near, int column) {
        assertThatThrownBy(() -> JqlParser.parse(query.strip()))
                .isInstanceOf(JqlException.class)
                .hasMessageContaining("Unexpected " + near)
                .satisfies(e -> assertThat(((JqlException) e).position().column()).isEqualTo(column));
    }

    @ParameterizedTest
    @ValueSource(strings = {"status = \"unterminated", "status = Done ; drop table issue"})
    void lexicalErrorsAreSyntaxErrorsToo(String query) {
        assertThatThrownBy(() -> JqlParser.parse(query)).isInstanceOf(JqlException.class);
    }

    @Test
    void overlongQueriesAreRefused() {
        String longQuery = "a = 1" + " OR a = 1".repeat(500);

        assertThatThrownBy(() -> JqlParser.parse(longQuery)).hasMessageContaining("longer than");
    }
}
