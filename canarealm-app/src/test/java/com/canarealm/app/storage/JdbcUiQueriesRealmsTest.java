// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.storage;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.app.storage.JdbcUiQueries.ProblemFilter;
import com.canarealm.app.storage.UiRows.ProblemCounts;
import com.canarealm.app.storage.UiRows.RealmRow;
import com.canarealm.app.web.UiFixtures;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class JdbcUiQueriesRealmsTest {

    private static final String URL = "http://localhost:8180";

    private final H2TestDatabase database = new H2TestDatabase();
    private final JdbcUiQueries queries = new JdbcUiQueries(database.jdbc(), database.analysisStore());

    @AfterEach
    void close() {
        database.close();
    }

    @Test
    void everyListAndCountStaysInsideItsRealmAndIdsFindTheirRealm() {
        UiFixtures.Ids shop = UiFixtures.incident(database.jdbc(), URL, "shop");
        UiFixtures.Ids partners = UiFixtures.incident(database.jdbc(), URL, "partners", false);
        assertThat(database.analysisStore().acceptProblem(shop.realm(), partners.warning(), "admin", "not here",
                Instant.parse("2026-12-28T10:00:00Z"))).isFalse();
        assertThat(database.analysisStore().acceptProblem(partners.realm(), partners.warning(), "admin", "expected",
                Instant.parse("2026-12-28T10:00:00Z"))).isTrue();

        assertThat(queries.realms(URI.create(URL))).extracting(RealmRow::name).containsExactly("shop", "partners");
        assertThat(queries.realms(URI.create("https://other.example.com"))).isEmpty();
        assertThat(queries.realmId(URI.create(URL), "partners")).contains(partners.realm());

        assertThat(queries.openCounts(shop.realm())).isEqualTo(new ProblemCounts(2, 1));
        assertThat(queries.openCounts(partners.realm())).isEqualTo(new ProblemCounts(2, 0));
        Map<Long, ProblemCounts> byRealm = queries.openCountsByRealm();
        assertThat(byRealm).containsEntry(shop.realm(), new ProblemCounts(2, 1))
                .containsEntry(partners.realm(), new ProblemCounts(2, 0));

        assertThat(queries.problems(shop.realm(), ProblemFilter.ALL, 0, 50).problems())
                .extracting(UiRows.Problem::id).containsExactlyInAnyOrder(shop.danger(), shop.warning(), shop.canary());
        assertThat(queries.problems(partners.realm(), ProblemFilter.OPEN, 0, 50).problems())
                .extracting(UiRows.Problem::id).containsExactlyInAnyOrder(partners.danger(), partners.canary());
        assertThat(queries.changes(shop.realm(), 0, 10).changes()).extracting(UiRows.ChangeSummary::id)
                .containsExactly(shop.change());
        assertThat(queries.changes(partners.realm(), 0, 10).changes()).extracting(UiRows.ChangeSummary::id)
                .containsExactly(partners.change());
        assertThat(queries.problem(shop.realm(), partners.danger())).isEmpty();
        assertThat(queries.changeDetail(shop.realm(), partners.change())).isEmpty();
        assertThat(queries.canaryRuns(partners.realm(), "canarealm-canary", 10)).extracting(UiRows.CanaryRun::id)
                .containsExactly(partners.canaryRun());

        assertThat(queries.realmOfProblem(partners.danger())).map(RealmRow::name).contains("partners");
        assertThat(queries.realmOfProblem(shop.canary())).map(RealmRow::name).contains("shop");
        assertThat(queries.realmOfChange(partners.change())).map(RealmRow::id).contains(partners.realm());
        assertThat(queries.realmOfChange(999_999)).isEmpty();
        assertThat(queries.realmOfUndoRun(1)).isEmpty();
        assertThat(queries.realm(shop.realm())).map(RealmRow::serverUrl).contains(URL);
    }
}
