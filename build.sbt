import ReleaseTransformations._

lazy val metadataSettings = Seq(
  name := "SBT Release Audit Tool",
  organization := "org.musigma",
  moduleName := "sbt-rat",
  licenses := Seq("Apache License, Version 2.0" -> url("https://www.apache.org/licenses/LICENSE-2.0.txt")),
  developers := List(
    Developer("jvz", "Matt Sicker", "mattsicker@apache.org", url("https://musigma.blog/")),
    Developer("stevedlawrence", "Steve Lawrence", "slawrence@apache.org", url("https://github.com/stevedlawrence"))
  ),
  scmInfo := Some(ScmInfo(url("https://github.com/jvz/sbt-rat"), "scm:git:git@github.com:jvz/sbt-rat.git")),
  homepage := Some(url("https://github.com/jvz/sbt-rat"))
)

lazy val buildSettings = Seq(
  crossScalaVersions := Seq("2.12.21", "3.9.0"),
  // Emit bytecode for the oldest JVM each sbt line supports: Java 8 for sbt 1.x, and Java 17 for sbt 2.
  javacOptions ++= {
    if (sys.props("java.specification.version") == "1.8") {
      Nil
    } else {
      val release = if (scalaBinaryVersion.value == "3") {
        "17"
      } else {
        "8"
      }
      Seq("--release", release)
    }
  },
  scalacOptions ++= {
    if (sys.props("java.specification.version") == "1.8") {
      Nil
    } else {
      val release = if (scalaBinaryVersion.value == "3") {
        "17"
      } else {
        "8"
      }
      Seq("-release", release)
    }
  },
  scalaVersion := "2.12.21",
  pluginCrossBuild / sbtVersion := {
    scalaBinaryVersion.value match {
      case "2.12" => "1.5.8"
      case _ => "2.1.4"
    }
  },
  libraryDependencies += "org.apache.rat" % "apache-rat-core" % "0.17",
  // compile against an old sbt 1.x for compatibility, but test with one that runs on current JDKs
  scriptedSbt := {
    scalaBinaryVersion.value match {
      case "2.12" => "1.13.2"
      case _ => (pluginCrossBuild / sbtVersion).value
    }
  },
  scriptedLaunchOpts ++= Seq("-Xmx1024M", "-Dplugin.version=" + version.value),
  console / initialCommands := "import org.musigma.sbt.rat._"
)

lazy val signatureSettings = Seq(
  usePgpKeyHex("CF71A1CAFE39DE54EE88333708CF5E81AFBAB81E"),
  useGpgPinentry := false,
  useGpgAgent := false,
// override gpg command to as workaround for https://github.com/sbt/sbt-pgp/issues/173
  Global / PgpKeys.gpgCommand := (baseDirectory.value / "gpg-no-tty").getAbsolutePath
)

lazy val releaseSettings = Seq(
  publishMavenStyle := true,
  pomIncludeRepository := { _ => false },
  publishTo := {
    if (isSnapshot.value) {
      Some("central-snapshots" at "https://central.sonatype.com/repository/maven-snapshots/")
    } else {
      localStaging.value
    }
  },
  releaseProcess := Seq(
    checkSnapshotDependencies,
    inquireVersions,
    runClean,
    releaseStepCommandAndRemaining("+scripted"),
    setReleaseVersion,
    commitReleaseVersion,
    tagRelease,
    releaseStepCommandAndRemaining("+publishSigned"),
    releaseStepCommand("sonaRelease"),
    setNextVersion,
    commitNextVersion,
    pushChanges
  )
)

lazy val packageSettings = for (task <- Seq(packageBin, packageSrc, packageDoc))
  yield (Compile / task / mappings) ++= Seq(
    (baseDirectory.value / "LICENSE", "META-INF/LICENSE"),
    (baseDirectory.value / "NOTICE", "META-INF/NOTICE")
  )

lazy val root = (project in file("."))
  .enablePlugins(SbtPlugin)
  .settings(metadataSettings: _*)
  .settings(buildSettings: _*)
  .settings(signatureSettings: _*)
  .settings(releaseSettings: _*)
  .settings(packageSettings: _*)
