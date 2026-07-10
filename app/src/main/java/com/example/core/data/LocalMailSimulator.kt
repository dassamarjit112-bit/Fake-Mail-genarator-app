package com.example.core.data

import java.text.SimpleDateFormat
import java.util.*

object LocalMailSimulator {

    private val SENDERS = listOf(
        "support@github.com",
        "security-noreply@google.com",
        "info@netflix.com",
        "billing@spotify.com",
        "orders@amazon.com",
        "newsletter@medium.com",
        "no-reply@slack.com",
        "team@figma.com"
    )

    private val SUBJECTS_AND_BODIES = listOf(
        Pair(
            "Successful sign-in to your GitHub account",
            """
            <div style="font-family: Arial, sans-serif; padding: 20px; color: #333; background-color: #f6f8fa; border: 1px solid #e1e4e8; border-radius: 6px;">
                <h2 style="color: #24292e;">Hey Developer!</h2>
                <p>We noticed a new login to your account from an unrecognized IP address:</p>
                <table style="width: 100%; margin: 15px 0; border-collapse: collapse;">
                    <tr style="background-color: #ffffff; border-bottom: 1px solid #e1e4e8;"><td style="padding: 8px; font-weight: bold;">Device:</td><td style="padding: 8px;">Linux Emulator / Android 16</td></tr>
                    <tr style="background-color: #ffffff; border-bottom: 1px solid #e1e4e8;"><td style="padding: 8px; font-weight: bold;">IP Address:</td><td style="padding: 8px;">192.168.1.102</td></tr>
                    <tr style="background-color: #ffffff; border-bottom: 1px solid #e1e4e8;"><td style="padding: 8px; font-weight: bold;">Location:</td><td style="padding: 8px;">Mountain View, CA, USA</td></tr>
                </table>
                <p>If this was you, you can safely ignore this email. Otherwise, please secure your account immediately by resetting your security keys.</p>
                <div style="margin-top: 20px; text-align: center;">
                    <a href="#" style="background-color: #2ea44f; color: white; padding: 10px 20px; text-decoration: none; border-radius: 6px; font-weight: bold; display: inline-block;">Secure Account</a>
                </div>
                <hr style="margin: 20px 0; border: 0; border-top: 1px solid #e1e4e8;">
                <p style="font-size: 11px; color: #586069;">This is an automated message sent by the GitHub Security Center.</p>
            </div>
            """.trimIndent()
        ),
        Pair(
            "Your weekly Netflix recommendations",
            """
            <div style="font-family: 'Helvetica Neue', Helvetica, Arial, sans-serif; background-color: #141414; color: #ffffff; padding: 30px; border-radius: 8px; max-width: 500px; margin: 0 auto;">
                <h1 style="color: #E50914; margin-bottom: 5px; text-align: center;">NETFLIX</h1>
                <p style="font-size: 16px; margin-bottom: 25px; text-align: center; color: #cccccc;">We've added some new movies and TV shows that we think you'll love.</p>
                <div style="background-color: #1f1f1f; padding: 15px; border-radius: 6px; margin-bottom: 15px;">
                    <h3 style="color: #ffffff; margin: 0 0 5px 0;">🔴 Cyber-Sec: The Digital Outlaws</h3>
                    <p style="font-size: 13px; color: #aaaaaa; margin: 0;">An action-packed tech documentary exploring edge routers, dns filters, and temporary identities.</p>
                </div>
                <div style="background-color: #1f1f1f; padding: 15px; border-radius: 6px; margin-bottom: 25px;">
                    <h3 style="color: #ffffff; margin: 0 0 5px 0;">🍿 Pixel Craft</h3>
                    <p style="font-size: 13px; color: #aaaaaa; margin: 0;">A deep dive into beautiful, hand-crafted user experiences that break standard boundaries.</p>
                </div>
                <div style="text-align: center;">
                    <a href="#" style="background-color: #E50914; color: white; padding: 12px 24px; text-decoration: none; border-radius: 4px; font-weight: bold; display: inline-block;">Watch Now</a>
                </div>
            </div>
            """.trimIndent()
        ),
        Pair(
            "Amazon.com: Order Confirmation #114-99827-2191",
            """
            <div style="font-family: sans-serif; padding: 20px; border: 1px solid #ddd; max-width: 600px; margin: auto;">
                <h2 style="color: #FF9900; border-bottom: 2px solid #FF9900; padding-bottom: 10px;">amazon.com</h2>
                <h3 style="margin-top: 15px;">Thank you for your order!</h3>
                <p>We will send a confirmation when your items ship. Your estimated delivery is tomorrow by 8 PM.</p>
                <div style="background-color: #f3f3f3; padding: 15px; margin: 15px 0;">
                    <p style="margin: 0; font-weight: bold;">Order Summary:</p>
                    <p style="margin: 5px 0 0 0; font-size: 14px;">1x Ultra-High-Speed Solid State Drive (2TB) - $149.99</p>
                    <p style="margin: 3px 0 0 0; font-size: 14px;">1x Custom mechanical keyboard kit (Cyan backlight) - $89.50</p>
                    <hr>
                    <p style="margin: 0; font-weight: bold; text-align: right; color: #B12704;">Total: $239.49</p>
                </div>
                <p style="font-size: 12px; color: #555;">Need to make changes? Go to Your Orders on Amazon.com to update address or cancel items.</p>
            </div>
            """.trimIndent()
        ),
        Pair(
            "Critical Security Alert for your Google Account",
            """
            <div style="font-family: Roboto, Arial, sans-serif; padding: 25px; border: 1px solid #dadce0; border-radius: 8px; max-width: 500px; margin: auto;">
                <img src="https://www.google.com/images/branding/googlelogo/1x/googlelogo_color_116x41dp.png" alt="Google" style="margin-bottom: 15px; height: 30px;">
                <h3 style="color: #c5221f; margin-top: 0;">Critical Security Alert</h3>
                <p>Google detected a new sign-in attempt to your account from a device using insecure DNS redirection.</p>
                <div style="background-color: #f8f9fa; border-left: 4px solid #c5221f; padding: 12px; margin: 15px 0;">
                    <p style="margin: 0; font-weight: bold;">Details:</p>
                    <p style="margin: 4px 0 0 0; font-size: 13px;">Device: Android 11+ Virtual Emulator</p>
                    <p style="margin: 2px 0 0 0; font-size: 13px;">Time: July 9, 2026, 6:50 PM UTC</p>
                </div>
                <p>If this attempt was not you, please verify your device signature and secure your credentials immediately.</p>
                <div style="margin-top: 20px;">
                    <a href="#" style="background-color: #1a73e8; color: white; padding: 10px 18px; text-decoration: none; border-radius: 4px; font-weight: bold; display: inline-block;">Check Activity</a>
                </div>
            </div>
            """.trimIndent()
        ),
        Pair(
            "Welcome to Premium! Let the music play 🎧",
            """
            <div style="font-family: Circular, Helvetica, Arial, sans-serif; background-color: #000000; color: #FFFFFF; padding: 30px; border-radius: 12px; max-width: 480px; margin: auto; text-align: center;">
                <div style="color: #1DB954; font-size: 32px; font-weight: bold; margin-bottom: 15px;">Spotify</div>
                <h2>You are now Premium!</h2>
                <p style="color: #b3b3b3; font-size: 14px; line-height: 1.5; margin: 15px 0 25px 0;">
                    Enjoy ad-free music, offline listening, and high-fidelity sound across all devices. We've updated your billing details on your secure device token.
                </p>
                <div style="background-color: #282828; padding: 15px; border-radius: 8px; text-align: left; margin-bottom: 25px;">
                    <p style="margin: 0; font-weight: bold; color: #1DB954;">Plan: Premium Individual</p>
                    <p style="margin: 5px 0 0 0; font-size: 13px; color: #b3b3b3;">Next invoice date: August 9, 2026</p>
                </div>
                <a href="#" style="background-color: #1DB954; color: black; padding: 12px 30px; text-decoration: none; border-radius: 30px; font-weight: bold; display: inline-block;">Listen Now</a>
            </div>
            """.trimIndent()
        )
    )

    fun generateRandomMessage(inboxId: String): MessageEntity {
        val randomIdx = (0..SUBJECTS_AND_BODIES.lastIndex).random()
        val randomSender = SENDERS.random()
        val subjectBody = SUBJECTS_AND_BODIES[randomIdx]
        
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val timestampString = sdf.format(Date())

        return MessageEntity(
            id = UUID.randomUUID().toString(),
            inboxId = inboxId,
            sender = randomSender,
            subject = subjectBody.first,
            htmlContent = subjectBody.second,
            createdAt = timestampString
        )
    }
}
