package com.sametgkte.fnfporter;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ports a Psych Engine mod folder to official Base Game / Polymod layout.
 * Logic mirrors FNF-Porter/Porter.py (psychtobase/main.py).
 */
public class Converter {

    public static void convert(String psychModFolder, String resultFolder, JSONObject options) throws Exception {
        long runtime = System.currentTimeMillis();
        FileOps.resetCopyFailures();
        AppLog.banner("NEW CONVERSION STARTED");
        AppLog.info(options.toString());

        File modRoot = new File(psychModFolder);
        String modFoldername = modRoot.getName();
        File outRoot = new File(resultFolder, modFoldername);
        if (!FileOps.folderMake(outRoot.getAbsolutePath())) {
            throw new java.io.IOException("Could not create mod output folder: " + outRoot.getAbsolutePath());
        }

        AppLog.info("Converting from " + modRoot.getAbsolutePath() + " to " + outRoot.getAbsolutePath());

        List<JSONObject> charts = new ArrayList<JSONObject>();
        Map<String, List<String>> characterMap = new HashMap<String, List<String>>();

        if (options.optBoolean("modpack_meta", false)) {
            convertMeta(modRoot, outRoot);
        }

        JSONObject chartOptions = Utils.optObj(options, "charts");
        if (chartOptions.optBoolean("songs", false)) {
            convertCharts(modRoot, outRoot, chartOptions.optBoolean("events", false), charts);
        }
        if (chartOptions.optBoolean("events", false)) {
            writeChangeCharacterScript(outRoot);
        }

        JSONObject charOpts = Utils.optObj(options, "characters");
        boolean convertCharacterData = charOpts.optBoolean("json", false);
        boolean copyCharacterSprites = charOpts.optBoolean("assets", false) || convertCharacterData;
        if (copyCharacterSprites) {
            // Character JSON references these files; don't generate a custom character that
            // silently falls back to the base-game sprite because its atlas was unchecked.
            copyCharacterAssets(modRoot, outRoot);
        }
        if (convertCharacterData) {
            convertCharacters(modRoot, outRoot, characterMap);
        }
        if (charOpts.optBoolean("icons", false)) {
            copyIcons(modRoot, outRoot, characterMap);
        }

        JSONObject songOpts = Utils.optObj(options, "songs");
        if (songOpts.optBoolean("inst", false) || songOpts.optBoolean("voices", false)
                || songOpts.optBoolean("music", false) || songOpts.optBoolean("sounds", false)
                || songOpts.optBoolean("split", false)) {
            copyAudio(modRoot, outRoot, songOpts, charts);
        }

        JSONObject weekOpts = Utils.optObj(options, "weeks");
        if (weekOpts.optBoolean("levels", false)) convertWeeks(modRoot, outRoot);
        if (weekOpts.optBoolean("props", false)) copyWeekProps(modRoot, outRoot);
        if (weekOpts.optBoolean("titles", false)) copyWeekTitles(modRoot, outRoot);

        if (options.optBoolean("stages", false)) convertStages(modRoot, outRoot);
        if (options.optBoolean("images", false)) copyImages(modRoot, outRoot);
        if (options.optBoolean("scripts", false)) convertScripts(modRoot, outRoot);

        int copyFailures = FileOps.getCopyFailureCount();
        if (copyFailures > 0) {
            AppLog.error("Conversion incomplete: " + copyFailures
                    + " file or folder copy operation(s) failed. Check the log and output folder before using this mod.");
            throw new java.io.IOException("Conversion incomplete: " + copyFailures + " file/folder copy operation(s) failed.");
        }
        AppLog.banner("CONVERSION COMPLETED");
        AppLog.info("Conversion done: Took " + ((System.currentTimeMillis() - runtime) / 1000.0) + "s");
    }

    private static void convertMeta(File modRoot, File outRoot) {
        AppLog.info("Converting pack.json");
        File pack = new File(modRoot, "pack.json");
        FileOps.folderMake(outRoot.getAbsolutePath());
        try {
            JSONObject meta;
            if (pack.exists()) {
                meta = PackConverter.convertPack(new JSONObject(FileOps.readText(pack)));
                AppLog.info("pack.json converted and saved");
            } else {
                meta = PackConverter.defaultPolymodMeta();
                AppLog.warn("pack.json not found. Replaced it with default");
            }
            FileOps.writeText(new File(outRoot, "_polymod_meta.json"), meta.toString(4));
        } catch (Exception e) {
            AppLog.error("Couldn't convert pack.json file", e);
        }

        AppLog.info("Copying pack.png");
        File packPng = new File(modRoot, "pack.png");
        File destIcon = new File(outRoot, "_polymod_icon.png");
        if (packPng.exists()) {
            FileOps.fileCopy(packPng.getAbsolutePath(), destIcon.getAbsolutePath());
        } else {
            AppLog.warn("pack.png not found. Replacing it with default");
            try {
                FileOps.writeBytes(destIcon, Constants.missingModImage());
            } catch (Exception e) {
                AppLog.error("Could not write default file", e);
            }
        }

        AppLog.info("Parsing and converting credits.txt");
        File credits = new File(modRoot, "data/credits.txt");
        if (credits.exists()) {
            try {
                String result = PackConverter.convertCredits(FileOps.readText(credits));
                FileOps.writeText(new File(outRoot, "mod-credits.txt"), result);
            } catch (Exception e) {
                AppLog.error("Could not convert credits.txt", e);
            }
        } else {
            AppLog.warn("Could not find " + credits.getAbsolutePath());
        }
    }

    private static void convertCharts(File modRoot, File outRoot, boolean events, List<JSONObject> charts) {
        File psychChartFolder = new File(modRoot, "data");
        FileOps.folderMake(new File(outRoot, "data/songs").getAbsolutePath());
        for (File song : FileOps.listAll(psychChartFolder)) {
            if (!song.isDirectory()) continue;
            AppLog.info("Loading charts in " + song.getAbsolutePath());
            try {
                ChartConverter songChart = new ChartConverter(song, outRoot, events);
                AppLog.info(song.getName() + " successfully initialized! Converting");
                songChart.convert();
                charts.add(songChart.summary());
                songChart.save();
            } catch (java.io.FileNotFoundException e) {
                AppLog.warn(song.getName() + " data not found! Skipping...");
            } catch (Exception e) {
                AppLog.error("Error converting chart " + song.getName(), e);
            }
        }
    }

    private static void writeChangeCharacterScript(File outRoot) {
        try {
            File scripts = new File(outRoot, "scripts");
            FileOps.folderMake(scripts.getAbsolutePath());
            File dest = new File(scripts, "ChangeCharacterEvent.hxc");
            // Content is shipped as an asset; MainActivity copies it into the converter via static holder.
            String contents = ChangeCharacterScript.CONTENTS;
            FileOps.writeText(dest, contents);
        } catch (Exception e) {
            AppLog.error("Failed creating the scripts folder", e);
        }
    }

    private static void copyCharacterAssets(File modRoot, File outRoot) {
        AppLog.info("Copying character assets...");
        File src = new File(modRoot, "images/characters");
        File dst = new File(outRoot, "shared/images/characters");
        if (!src.exists()) {
            AppLog.warn("No images/characters directory found; skipped character assets.");
            return;
        }
        AppLog.info("Copying character asset tree (including nested sprite/atlas folders)...");
        FileOps.treeCopy(src.getAbsolutePath(), dst.getAbsolutePath());
    }

    private static void convertCharacters(File modRoot, File outRoot, Map<String, List<String>> characterMap) {
        AppLog.info("Converting character jsons...");
        File src = new File(modRoot, "characters");
        File dst = new File(outRoot, "data/characters");
        FileOps.folderMake(dst.getAbsolutePath());
        for (File character : FileOps.listAll(src)) {
            AppLog.info("Checking if " + character.getName() + " is a file...");
            if (character.isFile() && character.getName().toLowerCase(Locale.US).endsWith(".json")) {
                try {
                    CharacterConverter converted = new CharacterConverter(character);
                    converted.save(dst);
                    String fileBasename = converted.iconID.replace("icon-", "").toLowerCase(Locale.US);
                    if (!characterMap.containsKey(fileBasename)) {
                        characterMap.put(fileBasename, new ArrayList<String>());
                    }
                    characterMap.get(fileBasename).add(converted.characterName);
                    AppLog.info("Saved " + converted.characterName + " to character map using their icon id: " + fileBasename + ".");
                } catch (Exception e) {
                    AppLog.error("Failed to convert character " + character.getName(), e);
                }
            } else {
                AppLog.warn(character.getName() + " is a directory, or not a json! Skipped");
            }
        }
    }

    private static void copyIcons(File modRoot, File outRoot, Map<String, List<String>> characterMap) {
        AppLog.info("Copying character icons...");
        File src = new File(modRoot, "images/icons");
        File dst = new File(outRoot, "images/icons");
        File freeplay = new File(outRoot, "images/freeplay/icons");
        FileOps.folderMake(dst.getAbsolutePath());
        FileOps.folderMake(freeplay.getAbsolutePath());
        for (File character : FileOps.listFiles(src, ".png")) {
            AppLog.info("Copying asset " + character.getName());
            try {
                String filename = character.getName();
                if (!filename.toLowerCase(Locale.US).startsWith("icon-")) {
                    AppLog.info("Icon file has no icon- prefix; normalizing copied name from '" + filename + "' to 'icon-" + filename + "'.");
                    filename = "icon-" + filename;
                }
                File dest = new File(dst, filename);
                FileOps.fileCopy(character.getAbsolutePath(), dest.getAbsolutePath());

                String key = filename.replaceFirst("(?i)^icon-", "").replaceFirst("(?i)\\.png$", "").toLowerCase(Locale.US);
                AppLog.info("Checking if " + key + " is in the characterMap");
                if (characterMap.containsKey(key)) {
                    try {
                        Bitmap img = BitmapFactory.decodeFile(character.getAbsolutePath());
                        if (img != null) {
                            int w = Math.min(150, img.getWidth());
                            int h = Math.min(150, img.getHeight());
                            Bitmap half = Bitmap.createBitmap(img, 0, 0, w, h);
                            Bitmap pixel = Bitmap.createScaledBitmap(half, 50, 50, false);
                            for (String characterName : characterMap.get(key)) {
                                File fp = new File(freeplay, characterName + "pixel.png");
                                FileOutputStream fos = new FileOutputStream(fp);
                                pixel.compress(Bitmap.CompressFormat.PNG, 100, fos);
                                fos.close();
                                AppLog.info("Saving converted freeplay icon to " + fp.getAbsolutePath());
                            }
                            if (pixel != half) pixel.recycle();
                            half.recycle();
                            img.recycle();
                        }
                    } catch (Exception e) {
                        AppLog.error("Failed to create character " + key + "'s freeplay icon", e);
                    }
                } else {
                    AppLog.info("Icon " + filename + " is not referenced by a converted character; copied only, no freeplay icon generated.");
                }
            } catch (Exception e) {
                AppLog.error("Could not copy asset " + character.getName(), e);
            }
        }
    }

    private static void copyAudio(File modRoot, File outRoot, JSONObject songOptions, List<JSONObject> charts) {
        File psychSongs = new File(modRoot, "songs");
        File bgSongs = new File(outRoot, "songs");
        boolean splitRequested = songOptions.optBoolean("split", false);
        if (splitRequested) {
            AppLog.warn("Vocal Split requires FFmpeg and is not available in the Android build. Voices.ogg will be copied instead.");
        }

        for (File song : FileOps.listAll(psychSongs)) {
            String unformatted = song.getName();
            String formatted = unformatted.replace(" ", "-").toLowerCase(Locale.US);
            AppLog.info("Checking if " + song.getName() + " is a valid song directory...");
            if (!song.isDirectory()) continue;
            AppLog.info("Copying files in " + song.getName());

            List<File> audios = FileOps.listAll(song);
            Set<String> names = new HashSet<String>();
            for (File a : audios) {
                if (a.isFile()) names.add(a.getName().toLowerCase(Locale.US));
            }
            boolean isPsych073 = names.contains("voices-opponent.ogg") && names.contains("voices-player.ogg");

            JSONObject chart = findChart(charts, unformatted);
            if (chart == null) chart = findSourceChart(modRoot, unformatted);
            if (isPsych073 && chart == null) {
                File expected = new File(new File(modRoot, "data"), unformatted);
                AppLog.warn(formatted + " has separated Psych 0.7.3 vocals, but no usable chart was found. Tried converted chart summary key '" + normalizeSongKey(unformatted) + "' and source folder " + expected.getAbsolutePath() + " (including JSON files inside it); original vocal names will be kept.");
            }

            for (File songFile : audios) {
                if (!songFile.isFile()) {
                    AppLog.info("Skipping nested song directory " + songFile.getName() + " (not an audio file).");
                    continue;
                }
                String name = songFile.getName();
                File destDir = new File(bgSongs, formatted);

                if ("Inst.ogg".equals(name) && songOptions.optBoolean("inst", false)) {
                    AppLog.info("Copying asset " + name);
                    FileOps.folderMake(destDir.getAbsolutePath());
                    FileOps.fileCopy(songFile.getAbsolutePath(), new File(destDir, name).getAbsolutePath());
                } else if (isPsych073 && chart != null && ("Voices-Player.ogg".equals(name) || "Voices-Opponent.ogg".equals(name))) {
                    FileOps.folderMake(destDir.getAbsolutePath());
                    try {
                        String who = "Voices-Player.ogg".equals(name)
                                ? chart.optString("player", "bf")
                                : chart.optString("opponent", "dad");
                        FileOps.fileCopy(songFile.getAbsolutePath(), new File(destDir, "Voices-" + who + ".ogg").getAbsolutePath());
                    } catch (Exception e) {
                        AppLog.error("Could not copy asset " + name, e);
                    }
                } else if (isPsych073 && chart == null) {
                    FileOps.folderMake(destDir.getAbsolutePath());
                    FileOps.fileCopy(songFile.getAbsolutePath(), new File(destDir, name).getAbsolutePath());
                } else if (songOptions.optBoolean("voices", false) || ("Voices.ogg".equals(name) && splitRequested)) {
                    AppLog.info("Copying asset " + name);
                    FileOps.folderMake(destDir.getAbsolutePath());
                    FileOps.fileCopy(songFile.getAbsolutePath(), new File(destDir, name).getAbsolutePath());
                }
            }
        }

        if (songOptions.optBoolean("sounds", false)) {
            copyTreeOrFiles(new File(modRoot, "sounds"), new File(outRoot, "sounds"));
        }
        if (songOptions.optBoolean("music", false)) {
            File dst = new File(outRoot, "music");
            FileOps.folderMake(dst.getAbsolutePath());
            for (File asset : FileOps.listAll(new File(modRoot, "music"))) {
                AppLog.info("Copying asset " + asset.getName());
                if (asset.isFile()) {
                    FileOps.fileCopy(asset.getAbsolutePath(), new File(dst, asset.getName()).getAbsolutePath());
                }
            }
        }
    }

    private static JSONObject findChart(List<JSONObject> charts, String songKey) {
        String wanted = normalizeSongKey(songKey);
        for (JSONObject c : charts) {
            if (wanted.equals(normalizeSongKey(c.optString("songKey", "")))) return c;
        }
        return null;
    }

    private static JSONObject findSourceChart(File modRoot, String songKey) {
        File folder = new File(new File(modRoot, "data"), songKey);
        AppLog.info("Looking for source chart for '" + songKey + "' in " + folder.getAbsolutePath());
        if (!folder.isDirectory()) {
            AppLog.info("Source chart folder not found: " + folder.getAbsolutePath());
            return null;
        }
        for (File file : FileOps.listFiles(folder, ".json")) {
            AppLog.info("Trying source chart path: " + file.getAbsolutePath());
            try {
                JSONObject root = new JSONObject(FileOps.readText(file));
                JSONObject song = root.optJSONObject("song");
                if (song == null) continue;
                JSONObject result = new JSONObject();
                result.put("songKey", songKey);
                result.put("player", song.optString("player1", "bf"));
                result.put("opponent", song.optString("player2", "dad"));
                AppLog.info("Using source chart " + file.getName() + " for audio vocal assignment (folder key: " + songKey + ").");
                return result;
            } catch (Exception e) {
                AppLog.warn("Could not read candidate source chart " + file.getAbsolutePath() + ": " + e.getMessage());
            }
        }
        AppLog.info("No readable source chart JSON found under " + folder.getAbsolutePath());
        return null;
    }

    private static String normalizeSongKey(String value) {
        if (value == null) return "";
        return value.trim().replace('\\', '/').replace(" ", "-").toLowerCase(Locale.US);
    }

    private static void copyTreeOrFiles(File src, File dst) {
        for (File asset : FileOps.listAll(src)) {
            AppLog.info("Checking on " + asset.getName());
            if (asset.isDirectory()) {
                AppLog.info(asset.getName() + " is a tree, attempting to copy it");
                FileOps.treeCopy(asset.getAbsolutePath(), new File(dst, asset.getName()).getAbsolutePath());
            } else {
                AppLog.info(asset.getName() + " is file, copying");
                FileOps.folderMake(dst.getAbsolutePath());
                FileOps.fileCopy(asset.getAbsolutePath(), new File(dst, asset.getName()).getAbsolutePath());
            }
        }
    }

    private static void convertWeeks(File modRoot, File outRoot) {
        AppLog.info("Converting weeks (levels)...");
        File src = new File(modRoot, "weeks");
        File dst = new File(outRoot, "data/levels");
        FileOps.folderMake(dst.getAbsolutePath());
        for (File week : FileOps.listFiles(src, ".json")) {
            try {
                AppLog.info("Loading " + week.getName() + " into the converter...");
                JSONObject weekJSON = new JSONObject(FileOps.readText(week));
                JSONObject converted = WeekConverter.convert(weekJSON, modRoot, week.getName());
                FileOps.writeText(new File(dst, week.getName()), converted.toString(4));
            } catch (Exception e) {
                AppLog.error("Error converting week " + week.getName(), e);
            }
        }
    }

    private static void copyWeekProps(File modRoot, File outRoot) {
        AppLog.info("Copying prop assets...");
        File src = new File(modRoot, "images/menucharacters");
        File dst = new File(outRoot, "images/storymenu/props");
        FileOps.folderMake(dst.getAbsolutePath());
        List<File> assets = new ArrayList<File>();
        assets.addAll(FileOps.listFiles(src, ".xml"));
        assets.addAll(FileOps.listFiles(src, ".png"));
        for (File asset : assets) {
            AppLog.info("Copying " + asset.getName());
            FileOps.fileCopy(asset.getAbsolutePath(), new File(dst, asset.getName()).getAbsolutePath());
        }
    }

    private static void copyWeekTitles(File modRoot, File outRoot) {
        AppLog.info("Copying level titles...");
        File src = new File(modRoot, "images/storymenu");
        File dst = new File(outRoot, "images/storymenu/titles");
        FileOps.folderMake(dst.getAbsolutePath());
        for (File asset : FileOps.listFiles(src, ".png")) {
            AppLog.info("Copying week title asset: " + asset.getName());
            FileOps.fileCopy(asset.getAbsolutePath(), new File(dst, asset.getName()).getAbsolutePath());
        }
    }

    private static void convertStages(File modRoot, File outRoot) {
        AppLog.info("Converting stages...");
        File src = new File(modRoot, "stages");
        File dst = new File(outRoot, "data/stages");
        FileOps.folderMake(dst.getAbsolutePath());
        for (File asset : FileOps.listFiles(src, ".json")) {
            AppLog.info("Converting " + asset.getName());
            try {
                JSONObject stageJSON = new JSONObject(FileOps.readText(asset));
                File lua = new File(asset.getAbsolutePath().replace(".json", ".lua"));
                JSONArray luaProps = new JSONArray();
                if (lua.exists()) {
                    AppLog.info("Parsing .lua with matching .json name: " + lua.getName());
                    luaProps = StageConverter.parseStageLua(lua);
                }
                JSONObject converted = StageConverter.convert(stageJSON, asset.getName(), luaProps);
                FileOps.writeText(new File(dst, asset.getName()), converted.toString(4));
            } catch (Exception e) {
                AppLog.error("Could not convert stage " + asset.getName(), e);
            }
        }
    }

    private static void convertScripts(File modRoot, File outRoot) {
        AppLog.info("Converting scripts (Lua -> HScript)...");
        int[] n = new int[]{0};
        Map<String, CachedLuaConversion> cache = new HashMap<String, CachedLuaConversion>();
        luaToHxcTree(new File(modRoot, "scripts"), new File(outRoot, "scripts"), n, LuaToHScript.Context.GENERIC, "", cache);
        luaToHxcTree(new File(modRoot, "custom_notetypes"), new File(outRoot, "scripts/notekinds"), n, LuaToHScript.Context.NOTE_KIND, "", cache);
        convertCustomEventTree(new File(modRoot, "custom_events"), new File(outRoot, "scripts/events"),
                n, cache, new HashMap<String, String>(), new HashMap<String, String>());
        File data = new File(modRoot, "data");
        if (data.isDirectory()) {
            for (File song : FileOps.listAll(data)) {
                if (!song.isDirectory()) continue;
                luaToHxcTree(song, new File(outRoot, "scripts/songs/" + song.getName()), n, LuaToHScript.Context.SONG, song.getName(), cache);
            }
        }
        if (n[0] == 0) AppLog.warn("No Lua scripts found");
        else AppLog.info("  " + n[0] + " Lua script(s) converted to .hxc");
    }

    private static class CachedLuaConversion {
        final String output;
        final List<String> warnings;
        CachedLuaConversion(String output, List<String> warnings) {
            this.output = output;
            this.warnings = new ArrayList<String>(warnings);
        }
    }

    private static String luaCacheKey(String source, LuaToHScript.Context context, String sourceId) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : digest) hex.append(String.format(Locale.US, "%02x", b & 0xff));
        return context.name() + "|" + (sourceId == null ? "" : sourceId) + "|" + hex.toString();
    }

    private static void luaToHxcTree(File src, File dst, int[] n, LuaToHScript.Context context, String contextId, Map<String, CachedLuaConversion> cache) {
        if (src == null || !src.exists()) return;
        File[] kids = src.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            if (f.isDirectory()) {
                luaToHxcTree(f, new File(dst, f.getName()), n, context, contextId, cache);
                continue;
            }
            if (!f.getName().toLowerCase(Locale.US).endsWith(".lua")) continue;
            try {
                FileOps.folderMake(dst.getAbsolutePath());
                String lua = FileOps.readText(f);
                String sourceId = contextId;
                if (sourceId == null || sourceId.length() == 0) {
                    sourceId = f.getName().replaceAll("(?i)\\.lua$", "");
                }
                String cacheKey = luaCacheKey(lua, context, sourceId);
                CachedLuaConversion cached = cache.get(cacheKey);
                if (cached == null) {
                    LuaToHScript conv = new LuaToHScript();
                    String converted = conv.convert(lua, context, sourceId);
                    cached = new CachedLuaConversion(converted, conv.warnings);
                    cache.put(cacheKey, cached);
                } else {
                    AppLog.info("    Reusing cached Lua conversion for identical content: " + f.getName());
                }
                String hx = cached.output;
                String outName = f.getName().replaceAll("(?i)\\.lua$", ".hxc");
                FileOps.writeText(new File(dst, outName), hx);
                File staleReport = new File(dst, outName + ".conversion-warnings.txt");
                if (staleReport.exists()) staleReport.delete();
                AppLog.info("  " + f.getName() + " -> " + outName);
                if (cached.warnings.size() > 0) {
                    AppLog.warn("    " + cached.warnings.size() + " review warning(s); see sidecar report");
                    StringBuilder report = new StringBuilder("FNF Porter: manual review required\nSource: ")
                            .append(f.getName()).append("\nContext: ").append(context).append(" / ").append(sourceId)
                            .append("\nDirection: Lua -> HScript (best-effort)\n\n");
                    for (String warning : cached.warnings) report.append("- ").append(warning).append("\n");
                    FileOps.writeText(new File(dst, outName + ".conversion-warnings.txt"), report.toString());
                }
                n[0]++;
            } catch (Exception e) {
                AppLog.error("  Failed " + f.getName(), e);
            }
        }
    }

    private static void convertCustomEventTree(File src, File dst, int[] n,
            Map<String, CachedLuaConversion> cache, Map<String, String> emittedIds,
            Map<String, String> emittedSources) {
        if (src == null || !src.exists()) return;
        File[] kids = src.listFiles();
        if (kids == null) return;
        for (File file : kids) {
            if (file.isDirectory()) {
                convertCustomEventTree(file, new File(dst, file.getName()), n, cache, emittedIds, emittedSources);
                continue;
            }
            if (!file.getName().toLowerCase(Locale.US).endsWith(".lua")) continue;

            try {
                String lua = FileOps.readText(file);
                Matcher callback = Pattern.compile("(?is)function\\s+onEvent\\s*\\(\\s*([A-Za-z_][A-Za-z0-9_]*)").matcher(lua);
                if (!callback.find()) {
                    FileOps.folderMake(dst.getAbsolutePath());
                    String report = "FNF Porter: custom event was not registered\\nSource: " + file.getName()
                            + "\\nReason: no onEvent callback was found. This file may be a global script or use callbacks that a ScriptedSongEvent cannot dispatch.\\n";
                    FileOps.writeText(new File(dst, file.getName() + ".conversion-warnings.txt"), report);
                    AppLog.warn("  " + file.getName() + " skipped: no onEvent callback; not creating an empty event class.");
                    continue;
                }

                String parameter = callback.group(1);
                List<String> eventIds = extractPsychEventIds(lua, parameter);
                boolean inferredId = eventIds.isEmpty();
                if (inferredId) eventIds.addAll(extractDocumentedPsychEventIds(file, lua));
                if (eventIds.isEmpty()) {
                    eventIds.add(file.getName().replaceAll("(?i)\\.lua$", ""));
                }

                String source = file.getPath();
                String sourceBase = file.getName().replaceAll("(?i)\\.lua$", "");
                String sourceHash = luaCacheKey(lua, LuaToHScript.Context.SONG_EVENT, "");
                for (String eventId : eventIds) {
                    if (eventId == null || eventId.trim().isEmpty()) continue;
                    String previousHash = emittedIds.get(eventId);
                    if (previousHash != null) {
                        if (previousHash.equals(sourceHash)) {
                            AppLog.info("  " + file.getName() + " -> " + eventId + " (identical event already emitted; skipped duplicate)");
                            continue;
                        }
                        String previousSource = emittedSources.get(eventId);
                        String previousBase = previousSource == null ? "" : new File(previousSource).getName().replaceAll("(?i)\\.lua$", "");
                        boolean preferCurrent = sourceBase.equalsIgnoreCase(eventId) && !previousBase.equalsIgnoreCase(eventId);
                        if (!preferCurrent) {
                            AppLog.warn("  Event ID '" + eventId + "' is declared by multiple different Lua files. Keeping "
                                    + previousSource + " and skipping " + file.getName()
                                    + " to avoid two ScriptedSongEvent classes competing for the same ID.");
                            FileOps.folderMake(dst.getAbsolutePath());
                            FileOps.writeText(new File(dst, safeEventFileName(eventId) + ".conflict.txt"),
                                    "Duplicate Psych event ID: " + eventId + "\\nKept: " + previousSource
                                            + "\\nSkipped: " + source + "\\nOnly one ScriptedSongEvent can own this ID safely.\\n");
                            continue;
                        }
                        AppLog.warn("  Replacing alternate custom-event copy for '" + eventId + "' with the canonical filename " + file.getName() + ".");
                    }
                    String classId = eventIds.size() > 1 ? eventId + "_" + sourceBase : eventId;
                    String cacheKey = luaCacheKey(lua, LuaToHScript.Context.SONG_EVENT, eventId + "|" + classId);
                    CachedLuaConversion cached = cache.get(cacheKey);
                    if (cached == null) {
                        LuaToHScript converter = new LuaToHScript();
                        String converted = converter.convert(lua, LuaToHScript.Context.SONG_EVENT,
                                eventId, classId, inferredId);
                        cached = new CachedLuaConversion(converted, converter.warnings);
                        cache.put(cacheKey, cached);
                    }
                    FileOps.folderMake(dst.getAbsolutePath());
                    String outName = safeEventFileName(classId) + ".hxc";
                    FileOps.writeText(new File(dst, outName), cached.output);
                    File reportFile = new File(dst, outName + ".conversion-warnings.txt");
                    if (cached.warnings.isEmpty()) {
                        if (reportFile.exists()) reportFile.delete();
                    } else {
                        StringBuilder report = new StringBuilder("FNF Porter: custom event requires manual review\\n")
                                .append("Source: ").append(file.getName()).append("\\n")
                                .append("Event ID: ").append(eventId).append("\\n")
                                .append("Context: SONG_EVENT / ScriptedSongEvent\\n")
                                .append("Direction: Psych Lua -> V-Slice HScript (best-effort)\\n\\n");
                        for (String warning : cached.warnings) report.append("- ").append(warning).append("\\n");
                        FileOps.writeText(reportFile, report.toString());
                    }
                    emittedIds.put(eventId, sourceHash);
                    emittedSources.put(eventId, source);
                    AppLog.info("  " + file.getName() + " -> scripts/events/" + outName + " (ID: " + eventId + ")");
                    n[0]++;
                }
            } catch (Exception e) {
                AppLog.error("  Failed custom event " + file.getName(), e);
            }
        }
    }

    private static List<String> extractPsychEventIds(String lua, String parameter) {
        List<String> ids = new ArrayList<String>();
        Matcher callback = Pattern.compile("(?is)function\\s+onEvent\\s*\\([^)]*\\)(.*?)(?=\\n\\s*function\\s+[A-Za-z_][A-Za-z0-9_]*\\s*\\(|\\z)").matcher(lua);
        String body = callback.find() ? callback.group(1) : lua;
        String quoted = "(['\\\"])(.*?)\\1";
        String escapedParam = Pattern.quote(parameter);
        String[] expressions = new String[] {
                "\\b" + escapedParam + "\\s*==\\s*" + quoted,
                quoted + "\\s*==\\s*\\b" + escapedParam + "\\b",
                "\\b" + escapedParam + "\\s*:\\s*lower\\(\\)\\s*==\\s*" + quoted,
                "string\\.lower\\(\\s*" + escapedParam + "\\s*\\)\\s*==\\s*" + quoted
        };
        for (String expression : expressions) {
            Matcher match = Pattern.compile(expression, Pattern.CASE_INSENSITIVE).matcher(body);
            while (match.find()) {
                String value = match.group(match.groupCount());
                if (value != null && !value.trim().isEmpty() && !ids.contains(value)) ids.add(value);
            }
        }
        return ids;
    }

    private static List<String> extractDocumentedPsychEventIds(File luaFile, String lua) {
        List<String> ids = new ArrayList<String>();
        String[] sources = new String[] { lua };
        String txtName = luaFile.getName().replaceAll("(?i)\\.lua$", ".txt");
        File description = new File(luaFile.getParentFile(), txtName);
        if (description.isFile()) {
            try {
                sources = new String[] { lua, FileOps.readText(description) };
            } catch (Exception e) {
                AppLog.warn("Could not read custom-event description " + description.getName());
            }
        }
        Pattern documented = Pattern.compile("(?im)^\\s*(?:--\\s*)?(?:event\\s+name|event)\\s*:\\s*([^\\r\\n]+)");
        for (String source : sources) {
            Matcher match = documented.matcher(source);
            while (match.find()) {
                String value = match.group(1).trim();
                if (!value.isEmpty() && !ids.contains(value)) ids.add(value);
            }
        }
        return ids;
    }

    private static String safeEventFileName(String eventId) {
        String safe = eventId == null ? "CustomEvent" : eventId.replaceAll("[^A-Za-z0-9_-]", "_");
        return safe.isEmpty() ? "CustomEvent" : safe;
    }

    private static void copyImages(File modRoot, File outRoot) {
        AppLog.info("Copying images");
        File src = new File(modRoot, "images");
        File dst = new File(outRoot, "shared/images");
        for (File asset : FileOps.listAll(src)) {
            AppLog.info("Checking on " + asset.getName());
            if (asset.isDirectory()) {
                AppLog.info(asset.getName() + " is directory, checking if it should be excluded...");
                if (!Constants.EXCLUDE_IMAGE_FOLDERS.contains(asset.getName())) {
                    AppLog.info(asset.getName() + " is not excluded... attempting to copy.");
                    FileOps.treeCopy(asset.getAbsolutePath(), new File(dst, asset.getName()).getAbsolutePath());
                } else {
                    AppLog.warn(asset.getName() + " is excluded. Skipped");
                }
            } else {
                AppLog.info(asset.getName() + " is file, copying");
                FileOps.folderMake(dst.getAbsolutePath());
                FileOps.fileCopy(asset.getAbsolutePath(), new File(dst, asset.getName()).getAbsolutePath());
            }
        }
    }
}
