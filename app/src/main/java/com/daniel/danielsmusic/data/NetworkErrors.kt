package com.daniel.danielsmusic.data

import java.io.IOException

/** Thrown when an online request fails because the device has no usable internet connection. */
class NoInternetException(cause: Throwable? = null) :
    IOException("No internet connection", cause)
