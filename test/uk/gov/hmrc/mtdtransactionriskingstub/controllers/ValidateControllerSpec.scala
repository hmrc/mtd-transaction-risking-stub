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

package uk.gov.hmrc.mtdtransactionriskingstub.controllers

import org.apache.pekko.actor.ActorSystem
import org.apache.pekko.stream.Materializer
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import play.api.http.Status.*
import play.api.libs.json.{JsObject, JsValue, Json}
import play.api.test.FakeRequest
import play.api.test.Helpers.{contentAsJson, defaultAwaitTimeout, header, status, stubControllerComponents}
import uk.gov.hmrc.mtdtransactionriskingstub.utils.StubResource

class ValidateControllerSpec extends AnyWordSpec, Matchers:

  private given system: ActorSystem  = ActorSystem("test")
  private given mat:    Materializer = Materializer(system)

  private val controller = new ValidateController(stubControllerComponents(), new StubResource)
  private val vrn        = "123456789"

  private val validBody: JsValue = Json.parse(
    """
      |{
      |  "periodKey": "AB12",
      |  "vatDueSales": 100.00,
      |  "vatDueAcquisitions": 100.00,
      |  "totalVatDue": 200.00,
      |  "vatReclaimedCurrPeriod": 100.00,
      |  "netVatDue": 100.00,
      |  "totalValueSalesExVAT": 500,
      |  "totalValuePurchasesExVAT": 500,
      |  "totalValueGoodsSuppliedExVAT": 500,
      |  "totalAcquisitionsExVAT": 500
      |}
      |""".stripMargin
  )

  // Fails validation on two rules
  private val invalidBody: JsValue =
    validBody.as[JsObject] + ("vatDueSales" -> Json.toJson("five")) + ("periodKey" -> Json.toJson("TOOLONG"))

  private def requestWith(body: JsValue, correlationId: Option[String] = None, scenario: Option[String] = None) =
    val headers = correlationId.map("X-CorrelationId" -> _).toSeq ++ scenario.map("Gov-Test-Scenario" -> _)
    FakeRequest("POST", s"/internal/validate/$vrn").withBody(body).withHeaders(headers*)

  "validateReturn" should :

    "return 200 with obligation JSON and a correlation header for a valid body with a known ended period" in :
      val result = controller.validateReturn(vrn)(requestWith(validBody, Some("test-id")))
      status(result) shouldBe OK
      (contentAsJson(result) \ "periodKey").as[String] shouldBe "AB12"
      header("X-CorrelationId", result) shouldBe Some("test-id")

    "generate a correlation id when the header is absent" in :
      val result = controller.validateReturn(vrn)(requestWith(validBody))
      status(result) shouldBe OK
      header("X-CorrelationId", result) shouldBe Some("no-correlation-id")

    "return 400 PERIOD_KEY_INVALID when no open obligation matches the period key" in :
      val requestBody = validBody.as[JsObject] + ("periodKey" -> Json.toJson("ZZ99"))
      val result      = controller.validateReturn(vrn)(requestWith(requestBody, Some("test-id")))

      status(result) shouldBe BAD_REQUEST
      (contentAsJson(result) \ "code").as[String] shouldBe "PERIOD_KEY_INVALID"
      (contentAsJson(result) \ "message").as[String] shouldBe "The supplied period key does not match an open obligation"
      header("X-CorrelationId", result) shouldBe Some("test-id")

    "return 403 TAX_PERIOD_NOT_ENDED for a period that has not ended" in :
      val requestBody = validBody.as[JsObject] + ("periodKey" -> Json.toJson("ZZ98"))
      val result      = controller.validateReturn(vrn)(requestWith(requestBody, Some("test-id")))

      status(result) shouldBe FORBIDDEN
      (contentAsJson(result) \ "code").as[String] shouldBe "TAX_PERIOD_NOT_ENDED"
      header("X-CorrelationId", result) shouldBe Some("test-id")

    "return 403 RULE_INSOLVENT_TRADER for an insolvent trader" in :
      val requestBody = validBody.as[JsObject] + ("periodKey" -> Json.toJson("ZZ97"))
      val result      = controller.validateReturn(vrn)(requestWith(requestBody, Some("test-id")))

      status(result) shouldBe FORBIDDEN
      (contentAsJson(result) \ "code").as[String] shouldBe "RULE_INSOLVENT_TRADER"
      header("X-CorrelationId", result) shouldBe Some("test-id")

    "return 503 SERVICE_UNAVAILABLE when the obligations lookup fails" in :
      val requestBody = validBody.as[JsObject] + ("periodKey" -> Json.toJson("ZZ96"))
      val result      = controller.validateReturn(vrn)(requestWith(requestBody, Some("test-id")))

      status(result) shouldBe SERVICE_UNAVAILABLE
      (contentAsJson(result) \ "code").as[String] shouldBe "SERVICE_UNAVAILABLE"
      header("X-CorrelationId", result) shouldBe Some("test-id")

    "return 400 with an INVALID_REQUEST wrapper and errors array when multiple rules fail" in :
      val result = controller.validateReturn(vrn)(requestWith(invalidBody, Some("test-id")))

      status(result) shouldBe BAD_REQUEST
      (contentAsJson(result) \ "code").as[String] shouldBe "INVALID_REQUEST"
      (contentAsJson(result) \ "errors").as[Seq[JsValue]] should not be empty

    "return 400 VRN_INVALID for a malformed VRN" in :
      val result = controller.validateReturn("notAVrn")(requestWith(validBody))
      status(result) shouldBe BAD_REQUEST
      (contentAsJson(result) \ "code").as[String] shouldBe "VRN_INVALID"

  "validateReturn with a Gov-Test-Scenario header" should :

    Seq(
      "INVALID_VRN"          -> BAD_REQUEST,
      "INVALID_PERIODKEY"    -> BAD_REQUEST,
      "INVALID_REQUEST"      -> BAD_REQUEST,
      "TAX_PERIOD_NOT_ENDED" -> FORBIDDEN,
      "INSOLVENT_TRADER"     -> FORBIDDEN
    ).foreach { (scenario, expectedStatus) =>
      s"return $expectedStatus with an error body for $scenario even with a valid body" in :
        val result = controller.validateReturn(vrn)(requestWith(validBody, Some("test-id"), Some(scenario)))

        status(result) shouldBe expectedStatus
        (contentAsJson(result) \ "code").as[String] should not be empty
        header("X-CorrelationId", result) shouldBe Some("test-id")
    }

    Seq("DEFAULT", "MULTIPLE_FEEDBACK", "NO_FEEDBACK").foreach { scenario =>
      s"return an obligation for $scenario even when the body would fail validation" in :
        val result = controller.validateReturn(vrn)(requestWith(invalidBody, Some("test-id"), Some(scenario)))

        status(result) shouldBe OK
        (contentAsJson(result) \ "periodKey").as[String] shouldBe "TOOLONG"
    }

    Seq("ZZ99", "ZZ98", "ZZ97", "ZZ96").foreach { periodKey =>
      s"ignore the special period key $periodKey for a feedback scenario" in :
        val requestBody = validBody.as[JsObject] + ("periodKey" -> Json.toJson(periodKey))
        val result      = controller.validateReturn(vrn)(requestWith(requestBody, scenario = Some("DEFAULT")))

        status(result) shouldBe OK
        (contentAsJson(result) \ "periodKey").as[String] shouldBe periodKey
    }

    "return an obligation for a feedback scenario even with a malformed VRN" in :
      val result = controller.validateReturn("notAVrn")(requestWith(validBody, scenario = Some("MULTIPLE_FEEDBACK")))

      status(result) shouldBe OK

    "return a test-only error for an unknown scenario" in :
      val result = controller.validateReturn(vrn)(requestWith(validBody, scenario = Some("NOT_A_SCENARIO")))

      status(result) shouldBe BAD_REQUEST
      (contentAsJson(result) \ "code").as[String] shouldBe "TEST_ONLY_UNMATCHED_STUB_ERROR"

    "return a test-only error for an acknowledge scenario" in :
      val result = controller.validateReturn(vrn)(requestWith(validBody, scenario = Some("ACKNOWLEDGEMENT_VALIDATION_FAILED")))

      status(result) shouldBe BAD_REQUEST
      (contentAsJson(result) \ "code").as[String] shouldBe "TEST_ONLY_UNMATCHED_STUB_ERROR"

    "treat '-' as no scenario so the body is validated" in :
      val result = controller.validateReturn(vrn)(requestWith(invalidBody, scenario = Some("-")))

      status(result) shouldBe BAD_REQUEST
      (contentAsJson(result) \ "code").as[String] shouldBe "INVALID_REQUEST"
