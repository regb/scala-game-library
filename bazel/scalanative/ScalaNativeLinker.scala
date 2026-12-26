import java.nio.file.{Files, Paths, StandardCopyOption}

import scala.scalanative.build.{Build, BuildTarget, Config, GC, Logger, Mode, NativeConfig}
import scala.scalanative.util.Scope

object ScalaNativeLinker {
  def main(args: Array[String]): Unit = {
    if (args.length < 11) {
      System.err.println(
        "usage: ScalaNativeLinker <classpath> <application|library-static> <mainClass> " +
          "<workDir> <output> <clang> <clang++> <targetTriple> <mode> <gc> <objects> [linkopts...]"
      )
      System.exit(2)
    }

    val classpath = args(0).split(":").filter(_.nonEmpty).map(path => Paths.get(path).toAbsolutePath).toSeq
    val buildTarget = args(1) match {
      case "application"    => BuildTarget.application
      case "library-static" => BuildTarget.libraryStatic
      case other             => throw new IllegalArgumentException(s"unsupported build target: $other")
    }
    val mainClass = Option(args(2)).filter(_.nonEmpty)
    val workDir = Paths.get(args(3)).toAbsolutePath
    val output = Paths.get(args(4)).toAbsolutePath
    val clang = Paths.get(args(5)).toAbsolutePath
    val clangPP = Paths.get(args(6)).toAbsolutePath
    val targetTriple = Option(args(7)).filter(_.nonEmpty)
    val mode = Mode(args(8))
    val gc = GC(args(9))
    // Absolute, as clang does not run in the folder of the build.
    val objects = args(10).split(":").filter(_.nonEmpty).map(path => Paths.get(path).toAbsolutePath.toString).toSeq
    val linkopts = objects ++ args.drop(11)
    val baseName = output.getFileName.toString.stripSuffix(".a").stripSuffix(".bin")

    Files.createDirectories(workDir)
    Files.createDirectories(output.getParent)

    val logger = new Logger {
      override def debug(msg: String): Unit = ()
      override def info(msg: String): Unit = println(msg)
      override def warn(msg: String): Unit = System.err.println(msg)
      override def error(msg: String): Unit = System.err.println(msg)
      override def trace(t: Throwable): Unit = t.printStackTrace()
    }

    val baseNativeConfig = NativeConfig.empty
      .withClang(clang)
      .withClangPP(clangPP)
      .withBuildTarget(buildTarget)
      .withMode(mode)
      .withGC(gc)
      .withLinkingOptions(linkopts)
      .withBaseName(baseName)
    val nativeConfig = targetTriple.fold(baseNativeConfig)(baseNativeConfig.withTargetTriple)

    val config = Config.empty
      .withBaseDir(workDir)
      .withModuleName(baseName)
      .withMainClass(mainClass)
      .withClassPath(classpath)
      .withLogger(logger)
      .withCompilerConfig(nativeConfig)

    given Scope = Scope.unsafe()
    val built = Build.buildCachedAwait(config)
    Files.copy(built, output, StandardCopyOption.REPLACE_EXISTING)
    if (buildTarget == BuildTarget.application) output.toFile.setExecutable(true)
  }
}
