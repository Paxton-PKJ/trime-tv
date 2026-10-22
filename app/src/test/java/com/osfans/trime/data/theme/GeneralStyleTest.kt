// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.theme

import com.osfans.trime.data.theme.model.GeneralStyle
import com.osfans.trime.util.yaml.Yaml
import com.osfans.trime.util.yaml.mapping
import io.kotest.core.spec.style.BehaviorSpec
import io.kotest.matchers.shouldBe
import java.io.File

class GeneralStyleTest :
    BehaviorSpec({
        Given("Correct trime.yaml") {
            val root = Yaml.parseToYamlNode(File("src/test/assets/trime.yaml").readText()).mapping!!

            When("loaded") {
                val generalStyle = GeneralStyle.decode(root["style"]!!)

                Then("it should decode boolean and font list values") {
                    generalStyle.autoCaps shouldBe false

                    generalStyle.candidateFont shouldBe listOf("han.ttf")
                }
            }

        }

        Given("Missing and invalid style values") {
            val root = Yaml.parseToYamlNode(File("src/test/assets/incorrect.yaml").readText()).mapping!!

            When("loaded") {
                val generalStyle = GeneralStyle.decode(root["style"]!!)

                Then("with default value without exception") {
                    generalStyle.autoCaps shouldBe false
                    generalStyle.candidateBorder shouldBe 0
                    generalStyle.candidateFont shouldBe emptyList()
                    generalStyle.commentPosition shouldBe GeneralStyle.CommentPosition.RIGHT
                    generalStyle.enterLabel.go shouldBe "go"
                }
            }

        }
    })
