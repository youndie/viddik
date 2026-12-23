package app

const val CONSTANT = "constant zero"

val static = "static zero"

inline fun inlined(use: (String) -> Unit) = use("inlined zero")

fun signature(n: Int) = "signature $n"
