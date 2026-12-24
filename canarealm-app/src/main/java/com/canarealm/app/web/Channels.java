// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
package com.canarealm.app.web;

import com.canarealm.app.alert.AlertChannels;
import java.util.ArrayList;
import java.util.List;

public final class Channels {

    public record Channel(String key, String name, String state, String style, boolean on) {
    }

    private Channels() {
    }

    public static List<Channel> of(AlertChannels channels, ProStatus pro) {
        List<Channel> list = new ArrayList<>();
        list.add(channels.names().contains("mail") ? new Channel("mail", "E-mail", "On", "ok", true)
                : new Channel("mail", "E-mail", "Off", "neutral", false));
        for (String[] chat : new String[][] {{"telegram", "Telegram"}, {"slack", "Slack"}}) {
            if (channels.names().contains(chat[0])) {
                list.add(new Channel(chat[0], chat[1], "On", "ok", true));
            } else if (!pro.on(ProStatus.CHAT_ALERTS)) {
                list.add(new Channel(chat[0], chat[1], pro.offBadge(), "outline", false));
            } else {
                list.add(new Channel(chat[0], chat[1], "Off", "neutral", false));
            }
        }
        return list;
    }

    public static String name(String key) {
        return switch (key) {
            case "mail" -> "E-mail";
            case "telegram" -> "Telegram";
            case "slack" -> "Slack";
            default -> key;
        };
    }
}
