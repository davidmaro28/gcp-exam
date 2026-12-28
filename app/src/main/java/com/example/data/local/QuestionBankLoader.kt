package com.example.data.local

import android.content.Context
import com.example.model.QuestionBankSummary
import com.example.model.QuestionEvaluation
import com.example.model.RawQuestionEn
import com.example.model.RawQuestionEs
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class QuestionBankLoader(private val context: Context) {

    private val moshi: Moshi = Moshi.Builder().build()

    suspend fun loadBank(): QuestionBankSummary = withContext(Dispatchers.IO) {
        val enType = Types.newParameterizedType(List::class.java, RawQuestionEn::class.java)
        val esType = Types.newParameterizedType(List::class.java, RawQuestionEs::class.java)

        val enAdapter = moshi.adapter<List<RawQuestionEn>>(enType)
        val esAdapter = moshi.adapter<List<RawQuestionEs>>(esType)

        val enJson = context.assets.open("questions_en.json").bufferedReader().use { it.readText() }
        val esJson = context.assets.open("questions_es.json").bufferedReader().use { it.readText() }

        val rawEn = enAdapter.fromJson(enJson).orEmpty()
        val rawEs = esAdapter.fromJson(esJson).orEmpty()

        QuestionEvaluation.buildQuestionBank(rawEn = rawEn, rawEs = rawEs)
    }
}
