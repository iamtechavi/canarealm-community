// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import com.canarealm.app.alert.AlertChannels;
import java.util.ArrayList;
import java.util.List;

public final class Channels {

    public record Channel(String key, String name, String state, String style, boolean on) {
    }

    public static final List<String> CHAT = List.of("telegram", "slack", "teams", "pagerduty");

    private static final String MAIL = "mail";

    private Channels() {
    }

    public static List<Channel> of(AlertChannels channels, ProStatus pro) {
        List<Channel> list = new ArrayList<>();
        list.add(channels.names().contains(MAIL) ? new Channel(MAIL, name(MAIL), "On", "ok", true)
                : new Channel(MAIL, name(MAIL), "Off", "neutral", false));
        for (String chat : CHAT) {
            if (channels.names().contains(chat)) {
                list.add(new Channel(chat, name(chat), "On", "ok", true));
            } else if (!pro.on(ProStatus.CHAT_ALERTS)) {
                list.add(new Channel(chat, name(chat), pro.offBadge(), "outline", false));
            } else {
                list.add(new Channel(chat, name(chat), "Off", "neutral", false));
            }
        }
        return list;
    }

    public static Channel find(List<Channel> channels, String key) {
        return channels.stream().filter(channel -> channel.key().equals(key)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no channel " + key));
    }

    public static List<Channel> compact(List<Channel> channels) {
        List<Channel> shown = new ArrayList<>();
        List<Channel> off = new ArrayList<>();
        for (Channel channel : channels) {
            (channel.on() || channel.key().equals(MAIL) ? shown : off).add(channel);
        }
        if (off.size() > 1 && off.stream().map(Channel::state).distinct().count() == 1) {
            shown.add(new Channel("chat", String.join(", ", off.stream().map(Channel::name).toList()), off.getFirst().state(),
                    off.getFirst().style(), false));
        } else {
            shown.addAll(off);
        }
        return shown;
    }

    public static String name(String key) {
        return AlertChannels.displayName(key);
    }
}
