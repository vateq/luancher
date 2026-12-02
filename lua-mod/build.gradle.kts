plugins {
    id("net.fabricmc.fabric-loom") version "1.17.20"
}

version = property("mod_version")!!
group = property("maven_group")!!

base { archivesName.set(property("archives_base_name") as String) }

repositories { mavenCentral() }

dependencies {
    minecraft("com.mojang:minecraft:${property("minecraft_version")}")
    implementation("net.fabricmc:fabric-loader:${property("fabric_loader_version")}")
    implementation("net.fabricmc.fabric-api:fabric-api:${property("fabric_api_version")}")

    // Native Lua 5.1.5 through LuaJava. Bundled inside the mod jar (jar-in-jar).
    val luajava = property("luajava_version")
    implementation("party.iroiro.luajava:luajava:$luajava")
    implementation("party.iroiro.luajava:lua51:$luajava")
    runtimeOnly("party.iroiro.luajava:lua51-platform:$luajava:natives-desktop")
    include("party.iroiro.luajava:luajava:$luajava")
    include("party.iroiro.luajava:lua51:$luajava")
    include("party.iroiro.luajava:lua51-platform:$luajava:natives-desktop")
    // Rhino runs the launcher's JavaScript translators (Lua <-> Python <-> blocks) in game.
    implementation("org.mozilla:rhino:1.8.0")
    include("org.mozilla:rhino:1.8.0")
    implementation("com.badlogicgames.gdx:gdx-jnigen-loader:2.5.2")
    include("com.badlogicgames.gdx:gdx-jnigen-loader:2.5.2")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(25)
    options.encoding = "UTF-8"
}

tasks.processResources {
    inputs.property("version", project.version)
    filesMatching("fabric.mod.json") { expand("version" to project.version) }
}
