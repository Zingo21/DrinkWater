package org.erbeenjoyers.drinkwater.api

/**
 * Where invite links point: `https://<server>/invite#<code>`. The server answers it with the web app, and Android opens
 * links to it in the app instead where the server vouches for the app (`/.well-known/assetlinks.json`).
 */
const val INVITE_PATH = "/invite"
