package com.sametgkte.fnfporter;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;

public class WeekConverter {

    public static JSONObject convert(JSONObject weekJSON, File modFolder, String weekFilename) throws Exception {
        JSONObject level = Constants.levelTemplate();
        String storyName = weekJSON.optString("storyName", "").trim();
        if (storyName.isEmpty()) storyName = weekFilename.replaceFirst("(?i)\\.json$", "");
        level.put("name", storyName);

        JSONArray songsOut = new JSONArray();
        JSONArray songsIn = weekJSON.optJSONArray("songs");
        if (songsIn != null) {
            for (int i = 0; i < songsIn.length(); i++) {
                JSONArray song = songsIn.optJSONArray(i);
                String name;
                if (song != null) {
                    name = song.optString(0, "").trim();
                } else {
                    Object entry = songsIn.opt(i);
                    name = entry instanceof String ? ((String) entry).trim() : "";
                }
                if (name.isEmpty() || "null".equalsIgnoreCase(name)) {
                    AppLog.warn("Skipping empty song entry " + i + " in week " + weekFilename);
                    continue;
                }
                songsOut.put(name.replace(" ", "-").toLowerCase(java.util.Locale.US));
            }
        }
        level.put("songs", songsOut);

        JSONArray props = level.getJSONArray("props");
        JSONArray weekChars = weekJSON.optJSONArray("weekCharacters");
        if (weekChars != null) {
            for (int i = 0; i < weekChars.length(); i++) {
                String charName = weekChars.optString(i, "").trim();
                if (charName.isEmpty() || "null".equalsIgnoreCase(charName)) {
                    AppLog.info("Empty weekCharacters slot " + i + " in " + weekFilename + " is intentional/unused; preserving the slot by skipping prop generation.");
                    continue;
                }
                JSONObject def = Constants.defaultProp(charName);
                if (def != null) {
                    props.put(def);
                    continue;
                }
                AppLog.info("Opening " + charName + ".json");
                File jsonFile = new File(modFolder, Constants.FILE_LOCS.get("WEEKCHARACTERJSON")[0] + charName + ".json");
                if (!jsonFile.exists()) {
                    AppLog.warn("Week prop '" + charName + "' is referenced by " + weekFilename + " but its JSON is missing at " + jsonFile.getAbsolutePath() + "; skipping this prop.");
                    continue;
                }
                try {
                    JSONObject wc = new JSONObject(FileOps.readText(jsonFile));
                    JSONObject prop = Constants.levelProp();
                    prop.put("assetPath", Constants.FILE_LOCS.get("WEEKCHARACTERASSET")[1] + wc.optString("image"));
                    prop.put("scale", wc.opt("scale"));
                    prop.put("offsets", wc.optJSONArray("position") == null ? new JSONArray() : wc.getJSONArray("position"));
                    JSONArray anims = new JSONArray();
                    JSONObject idle = Constants.levelPropAnim();
                    idle.put("name", "idle");
                    idle.put("prefix", wc.opt("idle_anim"));
                    anims.put(idle);
                    String confirm = wc.optString("confirm_anim", "");
                    if (confirm != null && confirm.length() > 0) {
                        JSONObject c = Constants.levelPropAnim();
                        c.put("name", "confirm");
                        c.put("prefix", confirm);
                        anims.put(c);
                    }
                    prop.put("animations", anims);
                    props.put(prop);
                } catch (Exception e) {
                    AppLog.error("Could not open " + charName + ".json", e);
                }
            }
        }

        if (weekJSON.has("freeplayColor")) {
            JSONArray col = weekJSON.optJSONArray("freeplayColor");
            int r = col == null ? 255 : col.optInt(0, 255);
            int g = col == null ? 255 : col.optInt(1, 255);
            int b = col == null ? 255 : col.optInt(2, 255);
            level.put("background", String.format("#%02X%02X%02X", r, g, b));
        } else {
            level.put("background", "#FFFFFF");
        }
        level.put("titleAsset", Constants.FILE_LOCS.get("WEEKIMAGE_WEEKJSON")[1] + weekFilename.replace(".json", ""));
        return level;
    }
}
