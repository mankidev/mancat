package com.mancat.local;

import java.util.HashMap;
import java.util.Map;

public final class TagInfo {

    private static final Map<String, String> ICON = new HashMap<>();
    private static final Map<String, String> CATEGORY_ICON = new HashMap<>();
    private static final Map<String, String> TEXT = new HashMap<>();

    private TagInfo() {
    }

    private static void put(String name, String icon, String text) {
        ICON.put(name, icon);
        if (text != null) TEXT.put(name, text);
    }

    static {
        put("Action", "swords", "Fights, chases and battles drive the story, with fast pacing and big set pieces.");
        put("Adventure", "map", "Characters travel, explore unknown places and face challenges along a journey.");
        put("Comedy", "laugh", "Made to make you laugh, through gags, funny characters or absurd situations.");
        put("Drama", "drama", "Focuses on emotional conflict, hard choices and how characters change.");
        put("Ecchi", "flame", "Playful sexual humor and fan service, without explicit content.");
        put("Fantasy", "wand_sparkles", "Set in worlds with magic, mythical creatures or rules that do not exist in ours.");
        put("Hentai", "flame", "Explicit adult content.");
        put("Horror", "skull", "Aims to frighten, with dread, the unknown, monsters or gore.");
        put("Mahou Shoujo", "sparkles", "Girls who gain magical powers, often transforming to fight evil.");
        put("Mecha", "bot", "Giant robots or piloted machines play a central role.");
        put("Music", "music", "Bands, idols, instruments and performing are at the heart of the story.");
        put("Mystery", "fingerprint", "A puzzle or crime to solve, with clues revealed bit by bit.");
        put("Psychological", "brain", "Explores the mind: mental states, manipulation and inner conflict.");
        put("Romance", "heart", "The relationship between characters falling in love is the main thread.");
        put("Sci-Fi", "rocket", "Built on science and technology: space, the future, AI or time travel.");
        put("Slice of Life", "coffee", "Everyday life in a calm rhythm, focused on small moments.");
        put("Sports", "trophy", "Training, teams and matches, with the drive to win and improve.");
        put("Supernatural", "ghost", "Ghosts, spirits, curses and powers beyond the natural world.");
        put("Thriller", "zap", "Tension and suspense, with danger and twists that keep you on edge.");
        put("Manga", "book_open", "Comics from Japan, usually black and white and read right to left.");
        put("Manhwa", "smartphone", "Comics from Korea, often in full color and read top to bottom as a webtoon.");
        put("Manhua", "scroll", "Comics from China or Taiwan, often in full color.");
        put("One-Shot", "file_text", "A complete story told in a single chapter.");
        put("Isekai", "door_open", null);
        put("Reincarnation", "rotate_ccw", null);
        put("Time Loop", "repeat", null);
        put("Time Manipulation", "hourglass", null);
        put("Martial Arts", "swords", null);
        put("Murim", "swords", null);
        put("Wuxia", "swords", null);
        put("Cultivation", "mountain", null);
        put("Revenge", "crosshair", null);
        put("Villainess", "crown", null);
        put("Royal Affairs", "crown", null);
        put("Nobility", "crown", null);
        put("School", "school", null);
        put("School Club", "school", null);
        put("Video Games", "gamepad_2", null);
        put("Virtual World", "gamepad_2", null);
        put("Dungeon", "castle", null);
        put("Medieval", "castle", null);
        put("Office Lady", "briefcase", null);
        put("Workplace", "briefcase", null);
        put("Cats", "cat", null);
        put("Animals", "dog", null);
        put("Food", "utensils", null);
        put("Cooking", "utensils", null);
        put("Military", "shield", null);
        put("Vampire", "moon", null);
        put("Demons", "flame", null);
        put("Gods", "sun", null);
        put("Space", "rocket", null);
        put("Urban", "building_2", null);
        put("Body Swapping", "users", null);
        put("Ensemble Cast", "users", null);
        put("Insects", "bug", null);
        put("Pirates", "ship", null);
        put("Aviation", "plane", null);
        put("Religion", "church", null);
        put("Gyaru", "sparkles", null);
        put("Tsundere", "heart", null);
        put("Idol", "music", null);
        put("Fitness", "dumbbell", null);
        put("Racing", "car", null);
        put("Agriculture", "leaf", null);
        put("Nature", "leaf", null);
        put("Swordplay", "sword", null);
        put("Theater", "theater", null);
        CATEGORY_ICON.put("Cast", "users");
        CATEGORY_ICON.put("Cast-Traits", "user");
        CATEGORY_ICON.put("Theme-Game-Sport", "trophy");
        CATEGORY_ICON.put("Theme-Arts-Music", "music");
        CATEGORY_ICON.put("Theme-Other-Vehicle", "car");
        CATEGORY_ICON.put("Theme-Other-Organisations", "building_2");
        CATEGORY_ICON.put("Theme-Sci-Fi-Mecha", "bot");
        CATEGORY_ICON.put("Demographic", "users");
        CATEGORY_ICON.put("Setting-Universe", "globe");
        CATEGORY_ICON.put("Setting-Time", "hourglass");
        CATEGORY_ICON.put("Setting-Scene", "map_pin");
        CATEGORY_ICON.put("Setting", "map_pin");
        CATEGORY_ICON.put("Technical", "layers");
        CATEGORY_ICON.put("Theme-Action", "swords");
        CATEGORY_ICON.put("Theme-Arts", "palette");
        CATEGORY_ICON.put("Theme-Comedy", "laugh");
        CATEGORY_ICON.put("Theme-Drama", "drama");
        CATEGORY_ICON.put("Theme-Fantasy", "wand_sparkles");
        CATEGORY_ICON.put("Theme-Game", "gamepad_2");
        CATEGORY_ICON.put("Theme-Romance", "heart");
        CATEGORY_ICON.put("Theme-Sci-Fi", "rocket");
        CATEGORY_ICON.put("Theme-Slice of Life", "coffee");
        CATEGORY_ICON.put("Theme-Other", "shapes");
        CATEGORY_ICON.put("Sexual Content", "flame");
    }

    static String text(String name) {
        return TEXT.get(name);
    }

    public static String icon(String name, String category) {
        String i = ICON.get(name);
        if (i != null) return i;
        for (String c = category; c != null && !c.isEmpty(); ) {
            i = CATEGORY_ICON.get(c);
            if (i != null) return i;
            int dash = c.lastIndexOf('-');
            c = dash > 0 ? c.substring(0, dash) : null;
        }
        return "tag";
    }
}
