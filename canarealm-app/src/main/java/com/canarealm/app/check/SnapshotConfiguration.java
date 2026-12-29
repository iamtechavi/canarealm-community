// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.check;

import com.canarealm.app.alert.AlertChannels;
import com.canarealm.app.config.KeycloakTargetConfiguration;
import com.canarealm.app.realms.RealmStates;
import com.canarealm.core.analysis.AnalysisStore;
import com.canarealm.core.analysis.ChangeAnalyzer;
import com.canarealm.core.analysis.FixNotes;
import com.canarealm.core.config.KeycloakTarget;
import com.canarealm.core.events.AdminEventReader;
import com.canarealm.core.keycloak.KeycloakAdminApi;
import com.canarealm.core.rules.FreeRules;
import com.canarealm.core.rules.Rule;
import com.canarealm.core.snapshot.RealmCollector;
import com.canarealm.core.snapshot.RealmNormalizer;
import com.canarealm.core.snapshot.SecretMasker;
import com.canarealm.core.snapshot.SnapshotRecorder;
import com.canarealm.core.snapshot.SnapshotStore;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class SnapshotConfiguration {

    private static final Logger log = LoggerFactory.getLogger(SnapshotConfiguration.class);

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    RealmStates realmStates(KeycloakTarget target) {
        return new RealmStates(target);
    }

    @Bean
    RealmCollector realmCollector(KeycloakAdminApi api, KeycloakTarget target) {
        return collector(api, target);
    }

    @Bean
    RealmNormalizer realmNormalizer(KeycloakTarget target) {
        return new RealmNormalizer(new SecretMasker(target.knownSecrets()));
    }

    @Bean
    RiskRules riskRules(ObjectProvider<ExtraRules> extra) {
        List<Rule> rules = new ArrayList<>(FreeRules.all());
        List<String> notes = new ArrayList<>();
        extra.orderedStream().forEach(more -> {
            rules.addAll(more.rules());
            if (!more.note().isBlank()) {
                notes.add(more.note());
            }
        });
        RiskRules risk = new RiskRules(rules);
        log.info("Risk rules on: {}{}", String.join(", ", risk.ids()), notes.isEmpty() ? ""
                : " (" + String.join("; ", notes) + ")");
        return risk;
    }

    @Bean
    ChangeAnalyzer changeAnalyzer(KeycloakTarget target, KeycloakAdminApi api, AnalysisStore store,
            AlertChannels channels, ProblemProperties problems, RiskRules rules, Clock clock,
            ObjectProvider<FixNotes> fixNotes) {
        return analyzer(target, api, store, channels, problems, rules, clock, fixNotes);
    }

    @Bean
    SnapshotRecorder snapshotRecorder(KeycloakTarget target, RealmCollector collector, RealmNormalizer normalizer,
            SnapshotStore store, ChangeAnalyzer analyzer, Clock clock, RealmStates states) {
        return new SnapshotRecorder(target, states.tracking(target.realm(), collector), normalizer, store, clock, analyzer);
    }

    @Bean
    CheckRunner checkRunner(SnapshotRecorder recorder, KeycloakTarget target, ObjectProvider<AfterCheck> afterChecks,
            RealmStates states) {
        return new CheckRunner(recorder, target, hooks(states, afterChecks));
    }

    public static Supplier<List<AfterCheck>> hooks(RealmStates states, ObjectProvider<AfterCheck> afterChecks) {
        AfterCheck tracking = states::checked;
        return () -> Stream.concat(Stream.of(tracking), afterChecks.orderedStream()).toList();
    }

    @Bean
    RealmWatch primaryRealmWatch(KeycloakTarget target, KeycloakAdminApi api, RealmCollector collector,
            CheckRunner runner) {
        return new RealmWatch(target.realm(), target, api, collector, runner);
    }

    @Bean
    ApplicationListener<ApplicationReadyEvent> watchedRealmsStartupLog(WatchedRealms realms, KeycloakTarget target) {
        return event -> {
            log.info(KeycloakTargetConfiguration.startupLine(target, realms.settings(), realms.refusal()));
            realms.startupLog();
        };
    }

    public static RealmCollector collector(KeycloakAdminApi api, KeycloakTarget target) {
        if (RealmStates.MASTER.equals(target.readerRealm())) {
            return new RealmCollector(api, RealmCollector.DEFAULT_PAGE_SIZE, RealmCollector.masterRealmRole(target.realm()),
                    "docs/realms.md");
        }
        return new RealmCollector(api);
    }

    public static ChangeAnalyzer analyzer(KeycloakTarget target, KeycloakAdminApi api, AnalysisStore store,
            AlertChannels channels, ProblemProperties problems, RiskRules rules, Clock clock,
            ObjectProvider<FixNotes> fixNotes) {
        return new ChangeAnalyzer(target, new AdminEventReader(api), store, rules.rules(), channels.names(), clock,
                Set.copyOf(problems.accepted()), (change, problem) -> fixNotes.orderedStream()
                        .map(note -> note.note(change, problem)).flatMap(Optional::stream).findFirst());
    }
}
