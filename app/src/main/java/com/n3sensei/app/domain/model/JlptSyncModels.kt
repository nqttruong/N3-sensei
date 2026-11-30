package com.n3sensei.app.domain.model

/** [level]: JLPT level code from Web ("N2"); null when Web gave none Android knows. */
data class JlptKnowledge(val id: String, val type: String, val title: String, val content: String, val linkedQuestionIds: List<String>, val level: String? = null)
/** [verifiedAnswerIndex] is 0-based into [options], as Web sends it. [level]: level of the question's exam; null when unknown. */
data class JlptQuestion(val id: String, val number: Int, val text: String, val options: List<String>, val verifiedAnswerIndex: Int?, val level: String? = null)
data class JlptReviewItem(val id: String, val serverId: String, val type: String, val questionId: String?, val knowledgeId: String?, val intervalMinutes: Long, val stepIndex: Int?, val level: String? = null)
data class JlptMistakeDetail(val question: JlptQuestion, val selectedIndex: Int?, val approvedExplanationJson: String?)
