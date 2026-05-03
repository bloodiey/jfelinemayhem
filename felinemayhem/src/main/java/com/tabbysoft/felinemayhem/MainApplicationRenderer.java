package com.tabbysoft.felinemayhem;

import org.lwjgl.*;
import org.lwjgl.fmod.FMOD;
import org.lwjgl.fmod.FMOD_CREATESOUNDEXINFO;
import org.lwjgl.glfw.*;
import org.lwjgl.opengl.*;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.lwjgl.glfw.Callbacks.*;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.system.MemoryStack.*;
import static org.lwjgl.system.MemoryUtil.*;

public class MainApplicationRenderer {

	public static final int RENDERER_OPENGL = 0;
	public static final int RENDERER_VULKAN = 1;
	public static final int FPS = 60;

	public int choosedrenderer = RENDERER_OPENGL;
	public float deltatime = 0.0f;

	private long window;
	private long fmodSystem = NULL;
	private long lastFrameTimeNs = 0;
	private final Map<String, TextureData> textureCache = new HashMap<>();
	private final List<Long> loadedSounds = new ArrayList<>();

	public MainApplicationRenderer() {
	}

	public void setRenderer(int renderer) {
		if (renderer != RENDERER_OPENGL && renderer != RENDERER_VULKAN) {
			throw new IllegalArgumentException("Unsupported renderer: " + renderer);
		}
		this.choosedrenderer = renderer;
	}

	public void run() {
		System.out.println("Hello LWJGL " + Version.getVersion() + " using " + (choosedrenderer == RENDERER_VULKAN ? "Vulkan" : "OpenGL"));
		init();
		loop();
		cleanup();
	}

	private void init() {
		GLFWErrorCallback.createPrint(System.err).set();

		if (!glfwInit()) {
			throw new IllegalStateException("Unable to initialize GLFW");
		}

		glfwDefaultWindowHints();
		glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
		glfwWindowHint(GLFW_RESIZABLE, GLFW_TRUE);

		if (choosedrenderer == RENDERER_VULKAN) {
			glfwWindowHint(GLFW_CLIENT_API, GLFW_NO_API);
		} else {
			glfwWindowHint(GLFW_CLIENT_API, GLFW_OPENGL_API);
			glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 2);
			glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 1);
		}

		window = glfwCreateWindow(640, 480, "Feline Mayhem Viewer", NULL, NULL);
		if (window == NULL) {
			throw new RuntimeException("Failed to create the GLFW window");
		}

		glfwSetKeyCallback(window, (windowHandle, key, scancode, action, mods) -> {
			if (key == GLFW_KEY_ESCAPE && action == GLFW_RELEASE) {
				glfwSetWindowShouldClose(windowHandle, true);
			}
		});

		try (MemoryStack stack = stackPush()) {
			IntBuffer pWidth = stack.mallocInt(1);
			IntBuffer pHeight = stack.mallocInt(1);

			glfwGetWindowSize(window, pWidth, pHeight);
			GLFWVidMode vidmode = glfwGetVideoMode(glfwGetPrimaryMonitor());
			glfwSetWindowPos(window,
				(vidmode.width() - pWidth.get(0)) / 2,
				(vidmode.height() - pHeight.get(0)) / 2);
		}

		if (choosedrenderer == RENDERER_OPENGL) {
			glfwMakeContextCurrent(window);
			glfwSwapInterval(0);
		}

		glfwShowWindow(window);

		if (choosedrenderer == RENDERER_OPENGL) {
			GL.createCapabilities();
			glEnable(GL_TEXTURE_2D);
			glEnable(GL_BLEND);
			glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
		}

		initFmod();
	}

	private void loop() {
		if (choosedrenderer == RENDERER_OPENGL) {
			glClearColor(0.1f, 0.1f, 0.1f, 1.0f);
		}

		lastFrameTimeNs = System.nanoTime();
		long targetFrameTimeNs = FPS > 0 ? 1_000_000_000L / FPS : 0L;

		while (!glfwWindowShouldClose(window)) {
			long frameStartNs = System.nanoTime();
			deltatime = (frameStartNs - lastFrameTimeNs) / 1_000_000_000.0f;
			lastFrameTimeNs = frameStartNs;

			if (choosedrenderer == RENDERER_OPENGL) {
				glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
			} else {
				renderVulkanFrame();
			}

			updateFmod();

			if (choosedrenderer == RENDERER_OPENGL) {
				glfwSwapBuffers(window);
			}

			glfwPollEvents();

			if (targetFrameTimeNs > 0) {
				long frameEndNs = System.nanoTime();
				long frameDuration = frameEndNs - frameStartNs;
				long sleepNs = targetFrameTimeNs - frameDuration;
				if (sleepNs > 0) {
					try {
						Thread.sleep(sleepNs / 1_000_000L, (int) (sleepNs % 1_000_000L));
					} catch (InterruptedException ignored) {
					}
				}
			}
		}
	}

	private void cleanup() {
		shutdownFmod();

		if (window != NULL) {
			glfwFreeCallbacks(window);
			glfwDestroyWindow(window);
		}

		glfwTerminate();
		glfwSetErrorCallback(null).free();
	}

	private void initFmod() {
		try (MemoryStack stack = stackPush()) {
			PointerBuffer systemPtr = stack.mallocPointer(1);
			int result = FMOD.FMOD_System_Create(systemPtr, FMOD.FMOD_VERSION);
			if (result != FMOD.FMOD_OK) {
				throw new IllegalStateException("FMOD_System_Create failed: " + result);
			}
			fmodSystem = systemPtr.get(0);
			result = FMOD.FMOD_System_Init(fmodSystem, 32, FMOD.FMOD_INIT_NORMAL, NULL);
			if (result != FMOD.FMOD_OK) {
				throw new IllegalStateException("FMOD_System_Init failed: " + result);
			}
		}
	}

	private void updateFmod() {
		if (fmodSystem != NULL) {
			FMOD.FMOD_System_Update(fmodSystem);
		}
	}

	private void shutdownFmod() {
		if (fmodSystem == NULL) {
			return;
		}

		for (long sound : loadedSounds) {
			FMOD.FMOD_Sound_Release(sound);
		}
		loadedSounds.clear();

		FMOD.FMOD_System_Close(fmodSystem);
		FMOD.FMOD_System_Release(fmodSystem);
		fmodSystem = NULL;
	}

	private void renderVulkanFrame() {
		// Vulkan rendering is not implemented in this example.
		// The window is created with GLFW_NO_API so this branch can
		// be expanded with a real Vulkan swapchain and render pass.
	}

	public void renderSound(String soundFile) {
		if (fmodSystem == NULL) {
			initFmod();
		}

		try (MemoryStack stack = stackPush()) {
			ByteBuffer pathBuffer = memUTF8(soundFile, true);
			PointerBuffer soundPtr = stack.mallocPointer(1);
			int result = FMOD.FMOD_System_CreateSound(fmodSystem, pathBuffer, FMOD.FMOD_DEFAULT, (FMOD_CREATESOUNDEXINFO) null, soundPtr);
			if (result != FMOD.FMOD_OK) {
				System.err.println("FMOD create sound failed: " + result);
				return;
			}

			long sound = soundPtr.get(0);
			loadedSounds.add(sound);
			PointerBuffer channelPtr = stack.mallocPointer(1);
			result = FMOD.FMOD_System_PlaySound(fmodSystem, sound, NULL, 0, channelPtr);
			if (result != FMOD.FMOD_OK) {
				System.err.println("FMOD play sound failed: " + result);
			}
		}
	}

	public void renderImage(String imagePath, float x, float y, float width, float height) {
		renderImage(imagePath, 0, 0, -1, -1, x, y, width, height, false, false);
	}

	public void renderImage(String imagePath, int srcX, int srcY, int srcW, int srcH, float x, float y, float width, float height) {
		renderImage(imagePath, srcX, srcY, srcW, srcH, x, y, width, height, false, false);
	}

	public void renderImage(String imagePath, int srcX, int srcY, int srcW, int srcH, float x, float y, float width, float height, boolean flipX, boolean flipY) {
		if (choosedrenderer == RENDERER_VULKAN) {
			System.out.println("Vulkan image rendering is not yet implemented: " + imagePath);
			return;
		}

		TextureData texture = loadTexture(imagePath);
		if (texture == null) {
			return;
		}

		int effectiveSrcW = srcW <= 0 ? texture.width : srcW;
		int effectiveSrcH = srcH <= 0 ? texture.height : srcH;

		drawTexturedQuad(texture, srcX, srcY, effectiveSrcW, effectiveSrcH, x, y, width, height, flipX, flipY);
	}

	public void renderAsepriteAnimation(AsepriteAtlas atlas, String tagName, AnimationRenderOptions options) {
		if (options == null) {
			options = new AnimationRenderOptions();
		}

		String resolvedTag = options.overrideTagName != null ? options.overrideTagName : tagName;
		AsepriteAtlas.FrameTag tag = atlas.getTag(resolvedTag);
		if (tag == null) {
			tag = atlas.getFirstTag();
		}
		if (tag == null) {
			return;
		}

		List<AsepriteAtlas.Frame> frames = atlas.getFramesForTag(tag.name);
		if (frames.isEmpty()) {
			return;
		}

		long elapsed = Math.max(0, options.elapsedTimeMs);
		float rate = Math.max(0.01f, options.playbackSpeed);
		long frameTime = options.overrideFrameDuration != null ? options.overrideFrameDuration : frames.get(0).duration;
		long totalDuration = 0;
		for (AsepriteAtlas.Frame frame : frames) {
			totalDuration += options.overrideFrameDuration != null ? options.overrideFrameDuration : frame.duration;
		}

		int chosenIndex;
		if (options.forcedFrameIndex != null) {
			chosenIndex = options.forcedFrameIndex;
		} else {
			long position = (long) (elapsed * rate);
			if (options.loop) {
				position %= totalDuration;
			}
			long accumulated = 0;
			chosenIndex = 0;
			for (int i = 0; i < frames.size(); i++) {
				long duration = options.overrideFrameDuration != null ? options.overrideFrameDuration : frames.get(i).duration;
				if (position < accumulated + duration) {
					chosenIndex = i;
					break;
				}
				accumulated += duration;
			}
		}

		chosenIndex = Math.max(0, Math.min(frames.size() - 1, chosenIndex));
		AsepriteAtlas.Frame selected = frames.get(chosenIndex);
		float drawWidth = options.overrideWidth != null ? options.overrideWidth : selected.w * options.scale;
		float drawHeight = options.overrideHeight != null ? options.overrideHeight : selected.h * options.scale;

		renderImage(atlas.getImagePath().toString(), selected.x, selected.y, selected.w, selected.h, options.x, options.y, drawWidth, drawHeight, options.flipX, options.flipY);
	}

	public void renderAsepriteAnimation(AsepriteAtlas atlas, String tagName, float x, float y, float scale, boolean loop) {
		AnimationRenderOptions options = new AnimationRenderOptions().setX(x).setY(y).setScale(scale).setLoop(loop);
		renderAsepriteAnimation(atlas, tagName, options);
	}

	private TextureData loadTexture(String imagePath) {
		if (textureCache.containsKey(imagePath)) {
			return textureCache.get(imagePath);
		}

		try {
			byte[] bytes = loadBytes(imagePath);
			if (bytes == null) {
				return null;
			}

			ByteBuffer buffer = (ByteBuffer) memAlloc(bytes.length);
			buffer.put(bytes);
			buffer.flip();
			try (MemoryStack stack = stackPush()) {
				IntBuffer width = stack.mallocInt(1);
				IntBuffer height = stack.mallocInt(1);
				IntBuffer comp = stack.mallocInt(1);
				ByteBuffer pixels = STBImage.stbi_load_from_memory(buffer, width, height, comp, 4);
				if (pixels == null) {
					System.err.println("Failed to load texture: " + STBImage.stbi_failure_reason());
					return null;
				}

				int textureId = glGenTextures();
				glBindTexture(GL_TEXTURE_2D, textureId);
				glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
				glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width.get(0), height.get(0), 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
				glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP);
				glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP);
				glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
				glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
				STBImage.stbi_image_free(pixels);

				TextureData textureData = new TextureData(textureId, width.get(0), height.get(0));
				textureCache.put(imagePath, textureData);
				return textureData;
			} finally {
				memFree(buffer);
			}
		} catch (IOException ex) {
			System.err.println("Failed to load image bytes: " + ex.getMessage());
			return null;
		}
	}

	private byte[] loadBytes(String imagePath) throws IOException {
		Path path = Paths.get(imagePath);
		if (Files.exists(path)) {
			return Files.readAllBytes(path);
		}

		try (InputStream input = MainApplicationRenderer.class.getResourceAsStream(imagePath.startsWith("/") ? imagePath : "/" + imagePath)) {
			if (input == null) {
				return null;
			}
			ByteArrayOutputStream baos = new ByteArrayOutputStream();
			byte[] buffer = new byte[8192];
			int read;
			while ((read = input.read(buffer)) != -1) {
				baos.write(buffer, 0, read);
			}
			return baos.toByteArray();
		}
	}

	private void drawTexturedQuad(TextureData texture, int srcX, int srcY, int srcW, int srcH, float x, float y, float width, float height, boolean flipX, boolean flipY) {
		float u0 = (float) srcX / texture.width;
		float v0 = (float) srcY / texture.height;
		float u1 = (float) (srcX + srcW) / texture.width;
		float v1 = (float) (srcY + srcH) / texture.height;

		if (flipX) {
			float temp = u0;
			u0 = u1;
			u1 = temp;
		}
		if (flipY) {
			float temp = v0;
			v0 = v1;
			v1 = temp;
		}

		glBindTexture(GL_TEXTURE_2D, texture.id);
		glBegin(GL_QUADS);
			glTexCoord2f(u0, v0);
			glVertex2f(x, y);
			glTexCoord2f(u1, v0);
			glVertex2f(x + width, y);
			glTexCoord2f(u1, v1);
			glVertex2f(x + width, y + height);
			glTexCoord2f(u0, v1);
			glVertex2f(x, y + height);
		glEnd();
	}

	private static class TextureData {
		final int id;
		final int width;
		final int height;

		TextureData(int id, int width, int height) {
			this.id = id;
			this.width = width;
			this.height = height;
		}
	}

	public static class AnimationRenderOptions {
		public float x = 0;
		public float y = 0;
		public float scale = 1;
		public boolean loop = true;
		public float playbackSpeed = 1.0f;
		public long elapsedTimeMs = 0;
		public Integer forcedFrameIndex;
		public Integer overrideFrameDuration;
		public Float overrideWidth;
		public Float overrideHeight;
		public String overrideTagName;
		public boolean flipX;
		public boolean flipY;

		public AnimationRenderOptions setX(float x) {
			this.x = x;
			return this;
		}

		public AnimationRenderOptions setY(float y) {
			this.y = y;
			return this;
		}

		public AnimationRenderOptions setScale(float scale) {
			this.scale = scale;
			return this;
		}

		public AnimationRenderOptions setLoop(boolean loop) {
			this.loop = loop;
			return this;
		}

		public AnimationRenderOptions setPlaybackSpeed(float playbackSpeed) {
			this.playbackSpeed = playbackSpeed;
			return this;
		}

		public AnimationRenderOptions setElapsedTimeMs(long elapsedTimeMs) {
			this.elapsedTimeMs = elapsedTimeMs;
			return this;
		}

		public AnimationRenderOptions setForcedFrameIndex(int forcedFrameIndex) {
			this.forcedFrameIndex = forcedFrameIndex;
			return this;
		}

		public AnimationRenderOptions setOverrideFrameDuration(int overrideFrameDuration) {
			this.overrideFrameDuration = overrideFrameDuration;
			return this;
		}

		public AnimationRenderOptions setOverrideWidth(float overrideWidth) {
			this.overrideWidth = overrideWidth;
			return this;
		}

		public AnimationRenderOptions setOverrideHeight(float overrideHeight) {
			this.overrideHeight = overrideHeight;
			return this;
		}

		public AnimationRenderOptions setOverrideTagName(String overrideTagName) {
			this.overrideTagName = overrideTagName;
			return this;
		}

		public AnimationRenderOptions setFlipX(boolean flipX) {
			this.flipX = flipX;
			return this;
		}

		public AnimationRenderOptions setFlipY(boolean flipY) {
			this.flipY = flipY;
			return this;
		}
	}

	public static void main(String[] args) {
		System.setProperty("org.lwjgl.librarypath", "target/natives");
		new MainApplicationRenderer().run();
	}
}
