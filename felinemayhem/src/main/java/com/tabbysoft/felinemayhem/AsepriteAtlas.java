package com.tabbysoft.felinemayhem;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class AsepriteAtlas {

	public static final class Frame {
		public final String name;
		public final int x;
		public final int y;
		public final int w;
		public final int h;
		public final int duration;

		public Frame(String name, int x, int y, int w, int h, int duration) {
			this.name = name;
			this.x = x;
			this.y = y;
			this.w = w;
			this.h = h;
			this.duration = duration;
		}
	}

	public static final class FrameTag {
		public final String name;
		public final int from;
		public final int to;
		public final String direction;

		public FrameTag(String name, int from, int to, String direction) {
			this.name = name;
			this.from = from;
			this.to = to;
			this.direction = direction;
		}
	}

	private final Path atlasPath;
	private final Path imagePath;
	private final int width;
	private final int height;
	private final Map<String, Frame> frames;
	private final Map<String, FrameTag> tags;
	private final List<String> orderedFrameNames;

	private AsepriteAtlas(Path atlasPath, Path imagePath, int width, int height, Map<String, Frame> frames, Map<String, FrameTag> tags, List<String> orderedFrameNames) {
		this.atlasPath = atlasPath;
		this.imagePath = imagePath;
		this.width = width;
		this.height = height;
		this.frames = Collections.unmodifiableMap(new LinkedHashMap<>(frames));
		this.tags = Collections.unmodifiableMap(new LinkedHashMap<>(tags));
		this.orderedFrameNames = Collections.unmodifiableList(new ArrayList<>(orderedFrameNames));
	}

	public static AsepriteAtlas load(Path atlasJsonPath) throws IOException {
		byte[] jsonBytes = Files.readAllBytes(atlasJsonPath);
		String json = new String(jsonBytes, StandardCharsets.UTF_8);
		return parse(json, atlasJsonPath);
	}

	private static AsepriteAtlas parse(String json, Path atlasJsonPath) {
		String imageFile = extractString(json, "\"image\"\\s*:\\s*\"([^\"]+)\"");
		int width = Integer.parseInt(extractString(json, "\"size\"\\s*:\\s*\\{[^}]*\"w\"\\s*:\\s*(\\d+)"));
		int height = Integer.parseInt(extractString(json, "\"size\"\\s*:\\s*\\{[^}]*\"h\"\\s*:\\s*(\\d+)"));
		Path imagePath = atlasJsonPath.getParent().resolve(imageFile).normalize();

		Map<String, Frame> frames = new LinkedHashMap<>();
		List<String> orderedFrameNames = new ArrayList<>();
		Pattern framePattern = Pattern.compile("\"([^\"]+)\"\\s*:\\s*\\{[^}]*\"frame\"\\s*:\\s*\\{[^}]*\"x\"\\s*:\\s*(\\d+)[^}]*\"y\"\\s*:\\s*(\\d+)[^}]*\"w\"\\s*:\\s*(\\d+)[^}]*\"h\"\\s*:\\s*(\\d+)[^}]*\\}[^}]*\"duration\"\\s*:\\s*(\\d+)", Pattern.DOTALL);
		Matcher frameMatcher = framePattern.matcher(json);
		while (frameMatcher.find()) {
			String name = frameMatcher.group(1);
			int x = Integer.parseInt(frameMatcher.group(2));
			int y = Integer.parseInt(frameMatcher.group(3));
			int w = Integer.parseInt(frameMatcher.group(4));
			int h = Integer.parseInt(frameMatcher.group(5));
			int duration = Integer.parseInt(frameMatcher.group(6));
			frames.put(name, new Frame(name, x, y, w, h, duration));
			orderedFrameNames.add(name);
		}

		Map<String, FrameTag> tags = new LinkedHashMap<>();
		Pattern tagPattern = Pattern.compile("\\{[^}]*\"name\"\\s*:\\s*\"([^\"]+)\"[^}]*\"from\"\\s*:\\s*(\\d+)[^}]*\"to\"\\s*:\\s*(\\d+)[^}]*\"direction\"\\s*:\\s*\"([^\"]+)\"[^}]*\\}", Pattern.DOTALL);
		Matcher tagMatcher = tagPattern.matcher(json);
		while (tagMatcher.find()) {
			String tagName = tagMatcher.group(1);
			int from = Integer.parseInt(tagMatcher.group(2));
			int to = Integer.parseInt(tagMatcher.group(3));
			String direction = tagMatcher.group(4);
			tags.put(tagName, new FrameTag(tagName, from, to, direction));
		}

		return new AsepriteAtlas(atlasJsonPath, imagePath, width, height, frames, tags, orderedFrameNames);
	}

	private static String extractString(String json, String regex) {
		Pattern pattern = Pattern.compile(regex, Pattern.DOTALL);
		Matcher matcher = pattern.matcher(json);
		if (!matcher.find()) {
			throw new IllegalArgumentException("Missing JSON value for pattern: " + regex);
		}
		return matcher.group(1);
	}

	public Path getAtlasPath() {
		return atlasPath;
	}

	public Path getImagePath() {
		return imagePath;
	}

	public int getWidth() {
		return width;
	}

	public int getHeight() {
		return height;
	}

	public List<String> getFrameNames() {
		return orderedFrameNames;
	}

	public Frame getFrame(String name) {
		return frames.get(name);
	}

	public FrameTag getTag(String name) {
		return tags.get(name);
	}

	public FrameTag getFirstTag() {
		return tags.values().stream().findFirst().orElse(null);
	}

	public List<Frame> getFramesForTag(String tagName) {
		FrameTag tag = tags.get(tagName);
		if (tag == null) {
			return Collections.emptyList();
		}
		List<Frame> result = new ArrayList<>();
		for (int index = tag.from; index <= tag.to && index < orderedFrameNames.size(); index++) {
			String frameKey = orderedFrameNames.get(index);
			Frame frame = frames.get(frameKey);
			if (frame != null) {
				result.add(frame);
			}
		}
		return result;
	}
}
