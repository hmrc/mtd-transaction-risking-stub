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

import play.api.Logging
import play.api.libs.json.{JsValue, Json}
import play.api.mvc.{Action, ControllerComponents, Result}
import uk.gov.hmrc.mtdtransactionriskingstub.services.{ObligationLookupError, ObligationStubService, VatValidatorService}
import uk.gov.hmrc.mtdtransactionriskingstub.utils.{GovTestScenario, StubResource}
import uk.gov.hmrc.play.bootstrap.backend.controller.BackendController

import javax.inject.{Inject, Singleton}
import scala.concurrent.Future

// Stub for vat-api validate which is the first call in the feedback flow
// With a Gov-Test-Scenario header the scenario decides the response whatever the request values are
@Singleton
class ValidateController @Inject() (cc: ControllerComponents, stubResource: StubResource) extends BackendController(cc), Logging:

  def validateReturn(vrn: String): Action[JsValue] = Action.async(parse.json) { request =>

    val correlationId = request.headers.get("X-CorrelationId").getOrElse("no-correlation-id")

    val result =
      if GovTestScenario.hasScenario(request.headers) then byScenario(GovTestScenario.effectiveScenario(request.headers), request.body, correlationId)
      else validate(vrn, request.body)

    Future.successful(result.withHeaders("X-CorrelationId" -> correlationId))
  }

  private def byScenario(scenario: String, body: JsValue, correlationId: String): Result =
    logger.info(s"$correlationId::[ValidateController][validateReturn] Gov-Test-Scenario $scenario")

    scenario match
      case value if GovTestScenario.validationErrors.contains(value) =>
        val (status, fileName) = GovTestScenario.validationErrors(value)
        Status(status)(stubResource.loadErrorResponse("feedback", fileName))

      case value if !GovTestScenario.isKnown(value) =>
        BadRequest(GovTestScenario.unmatched(value))

      // Feedback scenarios skip validation and the special period keys so the request always reaches RDS
      case _ =>
        val periodKey = (body \ "periodKey").asOpt[String].getOrElse("")
        Ok(Json.toJson(ObligationStubService.endedObligation(periodKey)))

  // No header so the normal stub behaviour
  private def validate(vrn: String, body: JsValue): Result =
    VatValidatorService.validate(vrn, body) match
      case Seq() =>
        val periodKey = (body \ "periodKey").asOpt[String].getOrElse("")
        ObligationStubService.lookupByPeriodKey(periodKey) match
          case Right(obligation)                          => Ok(Json.toJson(obligation))
          case Left(ObligationLookupError(status, error)) => Status(status)(error.singleForm)

      case Seq(single) =>
        BadRequest(single.singleForm)

      case many =>
        BadRequest(
          Json.obj(
            "code"    -> "INVALID_REQUEST",
            "message" -> "Invalid request",
            "errors"  -> many.map(_.bare)
          )
        )