// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.canarealm.app.alert.AlertChannels;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ChannelsTest {

    private static final ProStatus FREE = ProStatus.notInThisBuild();

    private static final ProStatus LICENSED = new ProStatus(true, "Licensed", List.of(
            new ProStatus.Feature(ProStatus.CHAT_ALERTS, "Telegram, Slack, Teams and PagerDuty alerts", true)));

    @Test
    void everyChatChannelIsListedWithItsBadge() {
        List<Channels.Channel> free = Channels.of(new AlertChannels(Set.of("mail")), FREE);

        assertThat(free).extracting(Channels.Channel::key).containsExactly("mail", "telegram", "slack", "teams",
                "pagerduty");
        assertThat(free).extracting(Channels.Channel::name).containsExactly("E-mail", "Telegram", "Slack",
                "Microsoft Teams", "PagerDuty");
        assertThat(free.subList(1, 5)).extracting(Channels.Channel::state).containsOnly("Not in this build");

        List<Channels.Channel> licensed = Channels.of(new AlertChannels(Set.of("teams", "pagerduty")), LICENSED);
        assertThat(Channels.find(licensed, "teams").on()).isTrue();
        assertThat(Channels.find(licensed, "pagerduty").state()).isEqualTo("On");
        assertThat(Channels.find(licensed, "slack").state()).isEqualTo("Off");
        assertThat(Channels.find(licensed, "mail").on()).isFalse();
    }

    @Test
    void theDashboardFoldsTheChatChannelsThatAreOffIntoOneLine() {
        List<Channels.Channel> free = Channels.compact(Channels.of(new AlertChannels(Set.of("mail")), FREE));

        assertThat(free).extracting(Channels.Channel::name).containsExactly("E-mail",
                "Telegram, Slack, Microsoft Teams, PagerDuty");
        assertThat(free.get(1).state()).isEqualTo("Not in this build");

        List<Channels.Channel> some = Channels.compact(Channels.of(new AlertChannels(Set.of("mail", "pagerduty")),
                LICENSED));
        assertThat(some).extracting(Channels.Channel::name).containsExactly("E-mail", "PagerDuty",
                "Telegram, Slack, Microsoft Teams");
    }

    @Test
    void namesOfStoredChannelsAreReadable() {
        assertThat(Channels.name("teams")).isEqualTo("Microsoft Teams");
        assertThat(Channels.name("pagerduty")).isEqualTo("PagerDuty");
        assertThat(Channels.name("other")).isEqualTo("other");
        assertThat(AlertChannels.displayName("mail")).isEqualTo("E-mail");
    }
}
