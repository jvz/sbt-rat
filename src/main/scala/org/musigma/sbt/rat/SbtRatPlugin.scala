/*
   Copyright 2018 Matt Sicker

   Licensed under the Apache License, Version 2.0 (the "License");
   you may not use this file except in compliance with the License.
   You may obtain a copy of the License at

       http://www.apache.org/licenses/LICENSE-2.0

   Unless required by applicable law or agreed to in writing, software
   distributed under the License is distributed on an "AS IS" BASIS,
   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
   See the License for the specific language governing permissions and
   limitations under the License.
 */
package org.musigma.sbt.rat

import org.apache.commons.io.function.IOSupplier
import org.apache.rat.analysis.matchers.FullTextMatcher
import org.apache.rat.commandline.StyleSheets
import org.apache.rat.document.{ DocumentName, FileDocument }
import org.apache.rat.license.{ ILicense, ILicenseFamily }
import org.apache.rat.license.LicenseSetFactory.LicenseFilter
import org.apache.rat.config.exclusion.StandardCollection
import org.apache.rat.report.claim.{ ClaimStatistic => RatReport }
import org.apache.rat.report.claim.ClaimStatistic.Counter
import org.apache.rat.walker.DirectoryWalker
import org.apache.rat.{ Defaults => RatDefaults, Reporter, ReportConfiguration }

import sbt.Keys._
import sbt._
import sbt.plugins.JvmPlugin

import scala.collection.JavaConverters._

object SbtRatPlugin extends AutoPlugin {

  override def trigger = allRequirements

  override def requires = JvmPlugin

  object autoImport {
    val ratCheck = taskKey[Unit]("Performs a release audit check")

    val ratReport = taskKey[RatReport]("Generates a release audit report")

    val ratReportExists = taskKey[Unit]("Fails if the rat report file does not exist")

    val ratAddDefaultLicenseMatchers = settingKey[Boolean]("Whether to add the default list of license matchers.")

    val ratLicenseFamilies = settingKey[Seq[String]]("Specifies the license families to accept.")

    val ratLicenses = settingKey[Seq[(String, String, String)]]("Extra license to match--each Seq item is a tuple of (category, name, license text)")

    val ratExcludes = settingKey[Seq[File]]("Files to exlucde from audit checks, relative to the baseDirectory")

    val ratParseSCMIgnoresAsExcludes = settingKey[Boolean]("Whether to parse source code management system (SCM) ignore files and use their contents as excludes.")

    val ratReportStyle = settingKey[String]("Which style of rat report to generate, either 'txt', or 'adoc'")

    val ratTarget = settingKey[File]("Output file to save the rat report to")

    val ratFailBinaries = settingKey[Boolean]("If true, causes ratCheck to fail if binaries are found")
  }

  import autoImport._

  override lazy val projectSettings: Seq[Setting[_]] = Seq(
    ratCheck := Compat.uncached(SbtRatCheck(
      ratReport.value,
      ratTarget.value,
      ratFailBinaries.value,
      streams.value.log
    )),
    ratReport := Compat.uncached(SbtRatReport(
      ratTarget.value,
      baseDirectory.value,
      ratAddDefaultLicenseMatchers.value,
      ratLicenseFamilies.value,
      ratLicenses.value,
      ratReportStyle.value,
      ratParseSCMIgnoresAsExcludes.value,
      (ratReport / includeFilter).value,
      (ratReport / excludeFilter).value
    )),
    ratReportExists := Compat.uncached {
      val report = ratTarget.value
      if (!report.exists) {
        sys.error(s"missing rat report: $report")
      }
    },
    ratAddDefaultLicenseMatchers := true,
    ratLicenseFamilies := Nil,
    ratLicenses := Nil,
    ratExcludes := Nil,
    ratParseSCMIgnoresAsExcludes := true,
    ratReportStyle := "txt",
    ratTarget := target.value / ("rat." + ratReportStyle.value),
    ratFailBinaries := false,
    ratReport / includeFilter := AllPassFilter,
    ratReport / excludeFilter := SbtRatExcludeFilter(
      baseDirectory.value,
      ratExcludes.value
    )
  )

  override lazy val buildSettings: Seq[Setting[_]] = Nil

  override lazy val globalSettings: Seq[Setting[_]] = Seq(
    ratCheck / aggregate := false,
    ratReport / aggregate := false
  )
}

object SbtRatExcludeFilter {

  def apply(baseDir: File, customExclusions: Seq[File]) = {
    val customExclusionsFilter = customExclusions.foldLeft(NothingFilter: sbt.FileFilter) {
      case (filter: FileFilter, exclusion) => filter || new SimpleFileFilter(file => {
        val rel = baseDir.relativize(file)
        rel.map { f =>
          // excludes a file if either
          // 1) the exclusion matches the exact path of the file
          // 2) the exclusion does not contain a parent directory (i.e.
          //    it's just a file name) and it matches the name of the file
          f.compareTo(exclusion) == 0 || new java.io.File(f.getName).compareTo(exclusion) == 0
        }.getOrElse(false)
      })
    }

    customExclusionsFilter
  }
}

object SbtRatReport {

  def apply(target: File, baseDir: File,
    addDefaultMatchers: Boolean, families: Seq[String], licenses: Seq[(String, String, String)],
    ratReportStyle: String,
    parseSCMIgnores: Boolean,
    includeFilter: FileFilter,
    excludeFilter: FileFilter): RatReport = {

    val targetDir = target.getAbsoluteFile.getParentFile
    if (!targetDir.exists()) targetDir.mkdirs()

    val config = new ReportConfiguration
    val defaults = if (addDefaultMatchers) {
      RatDefaults.builder().build()
    } else {
      RatDefaults.builder().noDefault().build()
    }
    config.setFrom(defaults)

    licenses.foreach { case (category, family, text) =>
      config.addFamily(
        ILicenseFamily.builder().setLicenseFamilyCategory(category).setLicenseFamilyName(family))
      config.addLicense(
        ILicense.builder().setFamily(category).setName(family).setMatcher(new FullTextMatcher(text)))
    }

    // approve every license whose family name was requested
    val approved = families.toSet
    config.getLicenseFamilies(LicenseFilter.ALL).asScala
      .filter { f => approved.contains(f.getFamilyName) }
      .foreach { f => config.addApprovedLicenseCategory(f.getFamilyCategory) }

    if (parseSCMIgnores) {
      config.addExcludedFileProcessor(StandardCollection.STANDARD_SCMS)
    }
    // Rat excludes whatever the filter accepts, whereas sbt includes by
    // include filter and then removes by exclude filter, only for files.
    config.addExcludedFilter(new java.io.FileFilter {
      override def accept(file: File): Boolean = {
        excludeFilter.accept(file) || (file.isFile && !includeFilter.accept(file))
      }
    })

    // the walker captures the exclusions, so it must be created after configuring them
    val baseName = DocumentName.builder(baseDir).build()
    config.addSource(new DirectoryWalker(new FileDocument(baseName, baseDir, config.getDocumentExcluder(baseName))))
    config.setOut(target)
    config.setStyleSheet(ratReportStyle match {
      case "adoc" => new IOSupplier[java.io.InputStream] {
        override def get(): java.io.InputStream = SbtRatPlugin.getClass.getResourceAsStream("/META-INF/asciidoc-rat.xsl")
      }
      case _ => StyleSheets.PLAIN.getStyleSheet
    })

    new Reporter(config).output()
  }

}

object SbtRatCheck {

  class UnapprovedLicenseException()
    extends RuntimeException("Unapproved licenses")
    with FeedbackProvidedException

  def apply(report: RatReport, target: File, failBinaries: Boolean, log: Logger): Unit = {

    val numUnApproved = report.getCounter(Counter.UNAPPROVED)
    if (numUnApproved > 0) {
      log.error(s"Unapproved licenses found: $numUnApproved. See full report in $target")
    }

    val numUnApprovedBinaries =
      if (failBinaries) {
        report.getCounter(Counter.BINARIES)
      } else {
        0
      }
    if (numUnApprovedBinaries > 0) {
      log.error(s"Unapproved binaries found: $numUnApprovedBinaries. See full report in $target")
    }

    if (numUnApproved + numUnApprovedBinaries > 0) {
      throw new UnapprovedLicenseException
    }
  }
}
