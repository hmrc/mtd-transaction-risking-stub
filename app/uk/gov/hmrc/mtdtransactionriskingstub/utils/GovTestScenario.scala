/*
 * Copyright 2026 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package uk.gov.hmrc.mtdtransactionriskingstub.utils

import play.api.libs.json.{JsObject, Json}
import play.api.mvc.Headers

// Gov-Test-Scenario values vendors can use in External Test and which stub answers each one
// Validation errors come from the vat-api stub and feedback outcomes come from the RDS stub
object GovTestScenario:

  val headerName = "Gov-Test-Scenario"

  private val defaultScenario = "DEFAULT"

  // An empty value or "-" means no scenario
  private def headerValue(headers: Headers): Option[String] =
    headers.get(headerName).map(_.trim).filter(value => value.nonEmpty && value != "-")

  // The requested scenario or DEFAULT when there is no header
  def effectiveScenario(headers: Headers): String =
    headerValue(headers).getOrElse(defaultScenario)

  def hasScenario(headers: Headers): Boolean =
    headerValue(headers).isDefined

  // Feedback errors answered by the vat-api stub so the request stops before RDS
  val validationErrors: Map[String, (Int, String)] = Map(
    "INVALID_VRN"          -> (400, "error-vrn-invalid.json"),
    "INVALID_PERIODKEY"    -> (400, "error-period-key-invalid.json"),
    "INVALID_REQUEST"      -> (400, "error-invalid-request.json"),
    "TAX_PERIOD_NOT_ENDED" -> (403, "error-tax-period.json"),
    "INSOLVENT_TRADER"     -> (403, "error-insolvent-trader.json")
  )

  // Feedback outcomes answered by the RDS generate stub
  val Default: String = defaultScenario
  val MultipleFeedback = "MULTIPLE_FEEDBACK"
  val NoFeedback       = "NO_FEEDBACK"

  val feedbackOutcomes: Set[String] = Set(Default, MultipleFeedback, NoFeedback)

  def isKnown(scenario: String): Boolean =
    validationErrors.contains(scenario) || feedbackOutcomes.contains(scenario)

  // Acknowledge outcomes answered by the RDS acknowledge stub as an RDS response
  val AcknowledgementValidationFailed = "ACKNOWLEDGEMENT_VALIDATION_FAILED"

  // Acknowledge errors answered by the RDS acknowledge stub with the old error status and file
  val acknowledgeErrors: Map[String, (Int, String)] = Map(
    "INVALID_VRN"           -> (400, "error-vrn-invalid.json"),
    "INVALID_REPORTID"      -> (400, "error-invalid-report-id.json"),
    "INVALID_DATETIME"      -> (400, "error-invalid-datetime.json"),
    "INVALID_CORRELATIONID" -> (400, "error-correlation-id.json"),
    "INVALID_CREDENTIALS"   -> (401, "error-invalid-credentials.json"),
    "NOT_AUTHORISED"        -> (403, "error-client-or-agent-not-authorised.json"),
    "NOT_FOUND"             -> (404, "error-matching-resource-not-found.json")
  )

  def unmatched(scenario: String): JsObject =
    Json.obj(
      "code"   -> "TEST_ONLY_UNMATCHED_STUB_ERROR",
      "reason" -> s"No stub data matched Gov-Test-Scenario: $scenario. This is a test error only."
    )