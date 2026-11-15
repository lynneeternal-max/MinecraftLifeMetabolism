
主开发文档：[系统规格](../.docs/design/system_spec.md)。

Installation information
=======

This template repository can be directly cloned to get you started with a new
mod. Simply create a new repository cloned from this one, by following the
instructions provided by [GitHub](https://docs.github.com/en/repositories/creating-and-managing-repositories/creating-a-repository-from-a-template).

Once you have your clone, simply open the repository in the IDE of your choice. The usual recommendation for an IDE is either IntelliJ IDEA or Eclipse.

If at any point you are missing libraries in your IDE, or you've run into problems you can
run `gradlew --refresh-dependencies` to refresh the local cache. `gradlew clean` to reset everything 
{this does not affect your code} and then start the process again.

Mapping Names:
============
By default, the MDK is configured to use the official mapping names from Mojang for methods and fields 
in the Minecraft codebase. These names are covered by a specific license. All modders should be aware of this
license. For the latest license text, refer to the mapping file itself, or the reference copy here:
https://github.com/NeoForged/NeoForm/blob/main/Mojang.md

Additional Resources: 
==========
Community Documentation: https://docs.neoforged.net/  
NeoForged Discord: https://discord.neoforged.net/

Local modpack development
=========================

The Gradle run configurations provide `connector.clean.path` from the
`neoFormRename` output so Connector can convert Fabric mods in userdev.

Aether 1.5.10 bundles Accessories beta.48, whose renderer mixins reference
synthetic lambda names that differ in NeoGradle's recompiled Minecraft jar.
For this local 1.21.1 / NeoForge 21.1.265 environment, run
`./tools/Repair-AccessoriesDev.ps1 -JdkHome '<path to Java 21>'` after copying
the original Aether jar into `run/client/mods`. The script checks the actual
development method names, backs up Aether under `run/client/mod-backups`, and
patches only the two Accessories selectors inside the local Aether copy.
It is safe to rerun against the already patched copy.

This is a development-only patch: use the original Aether jar in normal
launchers and distributed modpacks. To restore, copy the `.jar.original`
backup over the matching jar in `run/client/mods`. These local jars are not
included in the built Metabolism mod.
