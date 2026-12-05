package org.shanetwork.wallpanel_nebula.ext


fun String.convertStringToArray(str: String): Array<String> {
    val strSeparator = ","
    return str.split(strSeparator).toTypedArray()
}
