package desu.inugram.helpers.uploader

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import desu.inugram.helpers.InuPrefs
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.FileLog
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// entiny: everything the uploader keeps on the device; the github token is sealed with a keystore key that never leaves the phone
object UploaderStore {
    const val REPO_NAME = "entiny-uploader"
    const val WORKFLOW_FILE = "upload.yml"
    const val WORKFLOW_B64 = "bmFtZTogZW50aW55LXVwbG9hZApydW4tbmFtZTogdXBsb2FkICR7eyBpbnB1dHMucmVxdWVzdF9pZCB9fQoKb246CiAgd29ya2Zsb3dfZGlzcGF0Y2g6CiAgICBpbnB1dHM6CiAgICAgIHVybDoKICAgICAgICBkZXNjcmlwdGlvbjogZGlyZWN0IGRvd25sb2FkIGxpbmsKICAgICAgICByZXF1aXJlZDogdHJ1ZQogICAgICBmaWxlX25hbWU6CiAgICAgICAgZGVzY3JpcHRpb246IG9wdGlvbmFsIGZpbGUgbmFtZQogICAgICAgIHJlcXVpcmVkOiBmYWxzZQogICAgICAgIGRlZmF1bHQ6ICIiCiAgICAgIHRodW1iOgogICAgICAgIGRlc2NyaXB0aW9uOiAiMSB3aGVuIHRoZSBhcHAgc3RvcmVkIGFuIGljb24gaW4gdGh1bWJzLzxyZXF1ZXN0X2lkPi5qcGciCiAgICAgICAgcmVxdWlyZWQ6IGZhbHNlCiAgICAgICAgZGVmYXVsdDogIiIKICAgICAgY2hhdF9pZDoKICAgICAgICBkZXNjcmlwdGlvbjogdGVsZWdyYW0gY2hhdCB0aGF0IHJlY2VpdmVzIHRoZSBmaWxlCiAgICAgICAgcmVxdWlyZWQ6IHRydWUKICAgICAgcmVxdWVzdF9pZDoKICAgICAgICBkZXNjcmlwdGlvbjogaWQgdGhlIGFwcCB1c2VzIHRvIG1hdGNoIHRoZSBmaWxlCiAgICAgICAgcmVxdWlyZWQ6IHRydWUKCnBlcm1pc3Npb25zOgogIGNvbnRlbnRzOiB3cml0ZQoKam9iczoKICB1cGxvYWQ6CiAgICBydW5zLW9uOiB1YnVudHUtbGF0ZXN0CiAgICB0aW1lb3V0LW1pbnV0ZXM6IDkwCiAgICBlbnY6CiAgICAgIFVSTDogJHt7IGlucHV0cy51cmwgfX0KICAgICAgRklMRV9OQU1FOiAke3sgaW5wdXRzLmZpbGVfbmFtZSB9fQogICAgICBUSFVNQjogJHt7IGlucHV0cy50aHVtYiB9fQogICAgICBHSF9UT0tFTjogJHt7IGdpdGh1Yi50b2tlbiB9fQogICAgICBSRVBPOiAke3sgZ2l0aHViLnJlcG9zaXRvcnkgfX0KICAgICAgQ0hBVF9JRDogJHt7IGlucHV0cy5jaGF0X2lkIH19CiAgICAgIFJFUVVFU1RfSUQ6ICR7eyBpbnB1dHMucmVxdWVzdF9pZCB9fQogICAgICBCT1RfVE9LRU46ICR7eyBzZWNyZXRzLkJPVF9UT0tFTiB9fQogICAgICBUR19BUElfSUQ6ICR7eyBzZWNyZXRzLlRHX0FQSV9JRCB9fQogICAgICBUR19BUElfSEFTSDogJHt7IHNlY3JldHMuVEdfQVBJX0hBU0ggfX0KICAgIHN0ZXBzOgogICAgICAtIG5hbWU6IEhpZGUgdGhlIGxpbmsgZnJvbSB0aGUgbG9nCiAgICAgICAgcnVuOiBlY2hvICI6OmFkZC1tYXNrOjokVVJMIgoKICAgICAgLSBuYW1lOiBXcml0ZSB0aGUgcHJvZ3Jlc3MgaGVscGVyCiAgICAgICAgcnVuOiB8CiAgICAgICAgICBjYXQgPiAiJFJVTk5FUl9URU1QL3Byb2dyZXNzLnB5IiA8PCdQWScKICAgICAgICAgIGltcG9ydCBqc29uLCBvcywgc3lzLCB1cmxsaWIucGFyc2UsIHVybGxpYi5yZXF1ZXN0CiAgICAgICAgICBkZWYgaHVtYW4obik6CiAgICAgICAgICAgICAgbiA9IGZsb2F0KG4pCiAgICAgICAgICAgICAgZm9yIHUgaW4gKCJCIiwgIktCIiwgIk1CIiwgIkdCIik6CiAgICAgICAgICAgICAgICAgIGlmIG4gPCAxMDI0IG9yIHUgPT0gIkdCIjoKICAgICAgICAgICAgICAgICAgICAgIHJldHVybiAoIiUuMGYgJXMiIGlmIHUgPT0gIkIiIGVsc2UgIiUuMmYgJXMiKSAlIChuLCB1KQogICAgICAgICAgICAgICAgICBuIC89IDEwMjQKICAgICAgICAgIGRlZiBiYXIocCk6CiAgICAgICAgICAgICAgcCA9IG1heCgwLjAsIG1pbigxLjAsIHApKTsgZnVsbCA9IGludChwICogMTYpCiAgICAgICAgICAgICAgcmV0dXJuICLilogiICogZnVsbCArICLilpEiICogKDE2IC0gZnVsbCkgKyAiICAlZCUlIiAlIGludChwICogMTAwKQogICAgICAgICAgZGVmIGNsb2NrKHMpOgogICAgICAgICAgICAgIHMgPSBpbnQocyk7IHJldHVybiAiJWQ6JTAyZDolMDJkIiAlIChzIC8vIDM2MDAsIHMgJSAzNjAwIC8vIDYwLCBzICUgNjApIGlmIHMgPj0gMzYwMCBlbHNlICIlZDolMDJkIiAlIChzIC8vIDYwLCBzICUgNjApCiAgICAgICAgICBkZWYgY2FsbChtZXRob2QsICoqZGF0YSk6CiAgICAgICAgICAgICAgcmVxID0gdXJsbGliLnJlcXVlc3QuUmVxdWVzdCgiaHR0cHM6Ly9hcGkudGVsZWdyYW0ub3JnL2JvdCVzLyVzIiAlIChvcy5lbnZpcm9uWyJCT1RfVE9LRU4iXSwgbWV0aG9kKSwgZGF0YT11cmxsaWIucGFyc2UudXJsZW5jb2RlKGRhdGEpLmVuY29kZSgpKQogICAgICAgICAgICAgIHRyeToKICAgICAgICAgICAgICAgICAgcmV0dXJuIGpzb24ubG9hZCh1cmxsaWIucmVxdWVzdC51cmxvcGVuKHJlcSwgdGltZW91dD0yMCkpCiAgICAgICAgICAgICAgZXhjZXB0IEV4Y2VwdGlvbjoKICAgICAgICAgICAgICAgICAgcmV0dXJuIHt9CiAgICAgICAgICBtb2RlID0gc3lzLmFyZ3ZbMV0KICAgICAgICAgIHJpZCA9IG9zLmVudmlyb25bIlJFUVVFU1RfSUQiXQogICAgICAgICAgaWYgbW9kZSA9PSAibmFtZSI6CiAgICAgICAgICAgICAgaW1wb3J0IHJlCiAgICAgICAgICAgICAgYmFkID0gcmUuY29tcGlsZShyJ1tcXC86Kj8iPD58JGBceDAwLVx4MWZdJykKICAgICAgICAgICAgICBjbGVhbiA9IGxhbWJkYSBuOiBiYWQuc3ViKCJfIiwgdXJsbGliLnBhcnNlLnVucXVvdGUobikpLnN0cmlwKCkuc3RyaXAoIi4iKQogICAgICAgICAgICAgIHJlbW90ZSA9IGNsZWFuKG9zLmVudmlyb24uZ2V0KCJSRU1PVEUiLCAiIikpIG9yICJmaWxlIgogICAgICAgICAgICAgIG0gPSByZS5zZWFyY2gociJcLihbQS1aYS16MC05XXsxLDEwfSkkIiwgcmVtb3RlKQogICAgICAgICAgICAgIGV4dCA9IG0uZ3JvdXAoMSkgaWYgbSBlbHNlICIiCiAgICAgICAgICAgICAgd2FudCA9IGNsZWFuKG9zLmVudmlyb24uZ2V0KCJGSUxFX05BTUUiLCAiIikpCiAgICAgICAgICAgICAgaWYgd2FudCBhbmQgZXh0OgogICAgICAgICAgICAgICAgICBzdWZmaXggPSAiLiIgKyBleHQubG93ZXIoKQogICAgICAgICAgICAgICAgICB3aGlsZSB3YW50Lmxvd2VyKCkuZW5kc3dpdGgoc3VmZml4KToKICAgICAgICAgICAgICAgICAgICAgIHdhbnQgPSB3YW50WzogLWxlbihzdWZmaXgpXS5yc3RyaXAoIiAuIikKICAgICAgICAgICAgICAgICAgd2FudCA9ICh3YW50IG9yICJmaWxlIikgKyAiLiIgKyBleHQKICAgICAgICAgICAgICBwcmludCgod2FudCBvciByZW1vdGUpWzoxMjBdKQogICAgICAgICAgICAgIHN5cy5leGl0KDApCiAgICAgICAgICBpZiBtb2RlID09ICJzdGFydCI6CiAgICAgICAgICAgICAgciA9IGNhbGwoInNlbmRNZXNzYWdlIiwgY2hhdF9pZD1vcy5lbnZpcm9uWyJDSEFUX0lEIl0sIHRleHQ9IuKPsyAjZW50aW55X3dhaXQgJXNcbtis2KfYsdmNINin2YTYqtit2LbZitix4oCmIiAlIHJpZCkKICAgICAgICAgICAgICBwcmludChyLmdldCgicmVzdWx0Iiwge30pLmdldCgibWVzc2FnZV9pZCIsICIiKSkKICAgICAgICAgICAgICBzeXMuZXhpdCgwKQogICAgICAgICAgbWlkID0gb3MuZW52aXJvbi5nZXQoIk1TR19JRCIsICIiKQogICAgICAgICAgaWYgbm90IG1pZDoKICAgICAgICAgICAgICBzeXMuZXhpdCgwKQogICAgICAgICAgYSA9IHN5cy5hcmd2WzI6XQogICAgICAgICAgaWYgbW9kZSA9PSAiZG93biI6CiAgICAgICAgICAgICAgZG9uZSwgdG90YWwsIHNwZWVkLCBlbGFwc2VkLCBuYW1lID0gaW50KGFbMF0pLCBpbnQoYVsxXSksIGZsb2F0KGFbMl0pLCBmbG9hdChhWzNdKSwgYVs0XQogICAgICAgICAgICAgIGxpbmVzID0gWyLirIfvuI8g2KfZhNiq2YbYstmK2YQg2LnZhNmJIEdpdEh1YiIsIG5hbWVdCiAgICAgICAgICAgICAgaWYgdG90YWwgPiAwOgogICAgICAgICAgICAgICAgICBsaW5lcy5hcHBlbmQoYmFyKGRvbmUgLyB0b3RhbCkpCiAgICAgICAgICAgICAgICAgIGxpbmVzLmFwcGVuZCgiJXMgLyAlcyIgJSAoaHVtYW4oZG9uZSksIGh1bWFuKHRvdGFsKSkpCiAgICAgICAgICAgICAgICAgIGlmIHNwZWVkID4gMDoKICAgICAgICAgICAgICAgICAgICAgIGxpbmVzLmFwcGVuZCgi2KfZhNiz2LHYudipOiAlcy9zICAg2KfZhNmF2KrYqNmC2Yo6ICVzIiAlIChodW1hbihzcGVlZCksIGNsb2NrKCh0b3RhbCAtIGRvbmUpIC8gc3BlZWQpKSkKICAgICAgICAgICAgICBlbHNlOgogICAgICAgICAgICAgICAgICBsaW5lcy5hcHBlbmQoaHVtYW4oZG9uZSkpCiAgICAgICAgICAgICAgICAgIGlmIHNwZWVkID4gMDogbGluZXMuYXBwZW5kKCLYp9mE2LPYsdi52Kk6ICVzL3MiICUgaHVtYW4oc3BlZWQpKQogICAgICAgICAgICAgIGxpbmVzLmFwcGVuZCgi2KfZhNmF2K/YqTogJXMiICUgY2xvY2soZWxhcHNlZCkpCiAgICAgICAgICBlbGlmIG1vZGUgPT0gInVwIjoKICAgICAgICAgICAgICBzaXplLCBlbGFwc2VkLCBkc3BlZWQsIG5hbWUgPSBpbnQoYVswXSksIGZsb2F0KGFbMV0pLCBmbG9hdChhWzJdKSwgYVszXQogICAgICAgICAgICAgIGxpbmVzID0gWyLirIbvuI8g2KfZhNix2YHYuSDYpdmE2Ykg2KrZitmE2YrYrNix2KfZhSIsIG5hbWUsICLYp9mE2K3YrNmFOiAlcyIgJSBodW1hbihzaXplKSwgItmF2KrZiNiz2Lcg2LPYsdi52Kkg2KfZhNiq2YbYstmK2YQ6ICVzL3MiICUgaHVtYW4oZHNwZWVkKSwgItmF2K/YqSDYp9mE2LHZgdi5INit2KrZiSDYp9mE2KLZhjogJXMiICUgY2xvY2soZWxhcHNlZCldCiAgICAgICAgICBlbGlmIG1vZGUgPT0gImRvbmUiOgogICAgICAgICAgICAgIHNpemUsIGRzZWMsIHVzZWMsIG5hbWUgPSBpbnQoYVswXSksIGZsb2F0KGFbMV0pLCBmbG9hdChhWzJdKSwgYVszXQogICAgICAgICAgICAgIGxpbmVzID0gWyLinIUg2KfZg9iq2YXZhCIsIG5hbWUsIGJhcigxLjApLCAi2KfZhNit2KzZhTogJXMiICUgaHVtYW4oc2l6ZSksCiAgICAgICAgICAgICAgICAgICAgICAgItin2YTYqtmG2LLZitmEOiAlcyDYqNmF2KrZiNiz2LcgJXMvcyIgJSAoY2xvY2soZHNlYyksIGh1bWFuKHNpemUgLyBtYXgoZHNlYywgMC4xKSkpLAogICAgICAgICAgICAgICAgICAgICAgICLYp9mE2LHZgdi5OiAlcyDYqNmF2KrZiNiz2LcgJXMvcyIgJSAoY2xvY2sodXNlYyksIGh1bWFuKHNpemUgLyBtYXgodXNlYywgMC4xKSkpXQogICAgICAgICAgZWxzZToKICAgICAgICAgICAgICBsaW5lcyA9IFsi4p2MINmB2LTZhCIsICIgIi5qb2luKGEpXQogICAgICAgICAgY2FsbCgiZWRpdE1lc3NhZ2VUZXh0IiwgY2hhdF9pZD1vcy5lbnZpcm9uWyJDSEFUX0lEIl0sIG1lc3NhZ2VfaWQ9bWlkLCB0ZXh0PSIjZW50aW55X3dhaXQgJXNcbiIgJSByaWQgKyAiXG4iLmpvaW4obGluZXMpKQogICAgICAgICAgUFkKCiAgICAgIC0gbmFtZTogVGVsbCB0aGUgY2hhdCBpdCBzdGFydGVkCiAgICAgICAgcnVuOiB8CiAgICAgICAgICBtaWQ9JChweXRob24zICIkUlVOTkVSX1RFTVAvcHJvZ3Jlc3MucHkiIHN0YXJ0IHx8IHRydWUpCiAgICAgICAgICBlY2hvICJNU0dfSUQ9JG1pZCIgPj4gIiRHSVRIVUJfRU5WIgoKICAgICAgLSBuYW1lOiBTdGFydCBhIGxvY2FsIEJvdCBBUEkgc2VydmVyCiAgICAgICAgcnVuOiB8CiAgICAgICAgICBta2RpciAtcCAiJFJVTk5FUl9URU1QL2RsIiAiJFJVTk5FUl9URU1QL3RnIgogICAgICAgICAgZG9ja2VyIHJ1biAtZCAtLW5hbWUgYm90YXBpIC1wIDgwODE6ODA4MSBcCiAgICAgICAgICAgIC1lIFRFTEVHUkFNX0FQSV9JRD0iJFRHX0FQSV9JRCIgLWUgVEVMRUdSQU1fQVBJX0hBU0g9IiRUR19BUElfSEFTSCIgLWUgVEVMRUdSQU1fTE9DQUw9MSBcCiAgICAgICAgICAgIC12ICIkUlVOTkVSX1RFTVAvZGw6L2RsIiAtdiAiJFJVTk5FUl9URU1QL3RnOi92YXIvbGliL3RlbGVncmFtLWJvdC1hcGkiIFwKICAgICAgICAgICAgYWlvZ3JhbS90ZWxlZ3JhbS1ib3QtYXBpOmxhdGVzdAoKICAgICAgLSBuYW1lOiBEb3dubG9hZCB0aGUgZmlsZQogICAgICAgIGlkOiBkbAogICAgICAgIHJ1bjogfAogICAgICAgICAgc2V0IC1lCiAgICAgICAgICBjZCAiJFJVTk5FUl9URU1QL2RsIgogICAgICAgICAgaGVhZD0iJChjdXJsIC1zSUwgLS1tYXgtdGltZSAzMCAiJFVSTCIgfCB0ciAtZCAnXHInIHx8IHRydWUpIgogICAgICAgICAgcmVtb3RlPSIkKHByaW50ZiAnJXNcbicgIiRoZWFkIiB8IGdyZXAgLWkgJ15jb250ZW50LWRpc3Bvc2l0aW9uOicgfCB0YWlsIC0xIHwgc2VkIC1uICdzLy4qZmlsZW5hbWVcKlw/PVwoVVRGLTgnIicnIidcKVw/Ilw/XChbXiI7XSpcKSJcPy4qL1wyL2lwJykiCiAgICAgICAgICBbIC16ICIkcmVtb3RlIiBdICYmIHJlbW90ZT0iJChiYXNlbmFtZSAiJHtVUkwlJVw/Kn0iKSIKICAgICAgICAgIHRvdGFsPSIkKHByaW50ZiAnJXNcbicgIiRoZWFkIiB8IGdyZXAgLWkgJ15jb250ZW50LWxlbmd0aDonIHwgdGFpbCAtMSB8IGF3ayAne3ByaW50ICQyfScpIgogICAgICAgICAgWyAteiAiJHRvdGFsIiBdICYmIHRvdGFsPTAKICAgICAgICAgIG5hbWU9IiQoUkVNT1RFPSIkcmVtb3RlIiBweXRob24zICIkUlVOTkVSX1RFTVAvcHJvZ3Jlc3MucHkiIG5hbWUpIgogICAgICAgICAgc3RhcnQ9JChkYXRlICslcy4lTikKICAgICAgICAgIGlmIGNvbW1hbmQgLXYgYXJpYTJjID4vZGV2L251bGwgMj4mMTsgdGhlbgogICAgICAgICAgICBhcmlhMmMgLXEgLXggMTYgLXMgMTYgLWsgMU0gLS1maWxlLWFsbG9jYXRpb249bm9uZSAtLW1heC10cmllcz01IC0tcmV0cnktd2FpdD0zIC1vICIkbmFtZSIgIiRVUkwiICYKICAgICAgICAgIGVsc2UKICAgICAgICAgICAgY3VybCAtc0wgLS1mYWlsIC0tcmV0cnkgNSAtbyAiJG5hbWUiICIkVVJMIiAmCiAgICAgICAgICBmaQogICAgICAgICAgcGlkPSQhCiAgICAgICAgICBsYXN0PTA7IGxhc3R0PSRzdGFydAogICAgICAgICAgd2hpbGUga2lsbCAtMCAkcGlkIDI+L2Rldi9udWxsOyBkbwogICAgICAgICAgICBzbGVlcCA0CiAgICAgICAgICAgIGtpbGwgLTAgJHBpZCAyPi9kZXYvbnVsbCB8fCBicmVhawogICAgICAgICAgICBub3c9JChkYXRlICslcy4lTikKICAgICAgICAgICAgZ290PSQoZHUgLUIxICIkbmFtZSIgMj4vZGV2L251bGwgfCBjdXQgLWYxKTsgWyAteiAiJGdvdCIgXSAmJiBnb3Q9MAogICAgICAgICAgICBzcGVlZD0kKHB5dGhvbjMgLWMgInByaW50KG1heCgwLCgkZ290LSRsYXN0KS9tYXgoJG5vdy0kbGFzdHQsMC4xKSkpIikKICAgICAgICAgICAgZWw9JChweXRob24zIC1jICJwcmludCgkbm93LSRzdGFydCkiKQogICAgICAgICAgICBweXRob24zICIkUlVOTkVSX1RFTVAvcHJvZ3Jlc3MucHkiIGRvd24gIiRnb3QiICIkdG90YWwiICIkc3BlZWQiICIkZWwiICIkbmFtZSIgfHwgdHJ1ZQogICAgICAgICAgICBsYXN0PSRnb3Q7IGxhc3R0PSRub3cKICAgICAgICAgIGRvbmUKICAgICAgICAgIHdhaXQgJHBpZAogICAgICAgICAgZHNlYz0kKHB5dGhvbjMgLWMgImltcG9ydCB0aW1lO3ByaW50KHRpbWUudGltZSgpLSRzdGFydCkiKQogICAgICAgICAgc2l6ZT0kKHN0YXQgLWMgJXMgIiRuYW1lIikKICAgICAgICAgIGlmIFsgIiRzaXplIiAtZXEgMCBdOyB0aGVuIGVjaG8gInJlYXNvbj1lbXB0eSBmaWxlIiA+PiAiJEdJVEhVQl9PVVRQVVQiOyBleGl0IDE7IGZpCiAgICAgICAgICBpZiBbICIkc2l6ZSIgLWd0IDIwOTcxNTIwMDAgXTsgdGhlbiBlY2hvICJyZWFzb249ZmlsZSBpcyBsYXJnZXIgdGhhbiAyMDAwIE1CIiA+PiAiJEdJVEhVQl9PVVRQVVQiOyBleGl0IDE7IGZpCiAgICAgICAgICBlY2hvICJuYW1lPSRuYW1lIiA+PiAiJEdJVEhVQl9PVVRQVVQiCiAgICAgICAgICBlY2hvICJzaXplPSRzaXplIiA+PiAiJEdJVEhVQl9PVVRQVVQiCiAgICAgICAgICBlY2hvICJkc2VjPSRkc2VjIiA+PiAiJEdJVEhVQl9PVVRQVVQiCgogICAgICAtIG5hbWU6IEZldGNoIHRoZSBpY29uCiAgICAgICAgaWQ6IHRodW1iCiAgICAgICAgaWY6IGlucHV0cy50aHVtYiA9PSAnMScKICAgICAgICBydW46IHwKICAgICAgICAgIGlmIGN1cmwgLXNmTCAtSCAiQXV0aG9yaXphdGlvbjogQmVhcmVyICRHSF9UT0tFTiIgLUggIkFjY2VwdDogYXBwbGljYXRpb24vdm5kLmdpdGh1Yi5yYXciIFwKICAgICAgICAgICAgLW8gIiRSVU5ORVJfVEVNUC9kbC8udGh1bWIuanBnIiAiaHR0cHM6Ly9hcGkuZ2l0aHViLmNvbS9yZXBvcy8kUkVQTy9jb250ZW50cy90aHVtYnMvJFJFUVVFU1RfSUQuanBnIjsgdGhlbgogICAgICAgICAgICBlY2hvICJwYXRoPSRSVU5ORVJfVEVNUC9kbC8udGh1bWIuanBnIiA+PiAiJEdJVEhVQl9PVVRQVVQiCiAgICAgICAgICBmaQoKICAgICAgLSBuYW1lOiBVcGxvYWQgdG8gVGVsZWdyYW0KICAgICAgICBlbnY6CiAgICAgICAgICBOQU1FOiAke3sgc3RlcHMuZGwub3V0cHV0cy5uYW1lIH19CiAgICAgICAgICBTSVpFOiAke3sgc3RlcHMuZGwub3V0cHV0cy5zaXplIH19CiAgICAgICAgICBEU0VDOiAke3sgc3RlcHMuZGwub3V0cHV0cy5kc2VjIH19CiAgICAgICAgICBUSFVNQl9QQVRIOiAke3sgc3RlcHMudGh1bWIub3V0cHV0cy5wYXRoIH19CiAgICAgICAgcnVuOiB8CiAgICAgICAgICBzZXQgLWUKICAgICAgICAgIGZvciBpIGluICQoc2VxIDEgMzApOyBkbwogICAgICAgICAgICBjdXJsIC1zICJodHRwOi8vbG9jYWxob3N0OjgwODEvYm90JEJPVF9UT0tFTi9nZXRNZSIgfCBncmVwIC1xICcib2siOnRydWUnICYmIGJyZWFrCiAgICAgICAgICAgIHNsZWVwIDIKICAgICAgICAgIGRvbmUKICAgICAgICAgIGRzcGVlZD0kKHB5dGhvbjMgLWMgInByaW50KCRTSVpFL21heCgkRFNFQywwLjEpKSIpCiAgICAgICAgICBjYXB0aW9uPSIjZW50aW55X3VwICRSRVFVRVNUX0lECiAgICAgICAgICAkTkFNRSIKICAgICAgICAgIHRodW1iX2FyZ3M9KCkKICAgICAgICAgIGlmIFsgLW4gIiRUSFVNQl9QQVRIIiBdOyB0aGVuIHRodW1iX2FyZ3M9KC1GICJ0aHVtYm5haWw9QCRUSFVNQl9QQVRIO3R5cGU9aW1hZ2UvanBlZyIpOyBmaQogICAgICAgICAgc3RhcnQ9JChkYXRlICslcy4lTikKICAgICAgICAgIGN1cmwgLXMgLS1tYXgtdGltZSAzMDAwIC1vICIkUlVOTkVSX1RFTVAvdXAuanNvbiIgImh0dHA6Ly9sb2NhbGhvc3Q6ODA4MS9ib3QkQk9UX1RPS0VOL3NlbmREb2N1bWVudCIgXAogICAgICAgICAgICAtRiBjaGF0X2lkPSIkQ0hBVF9JRCIgXAogICAgICAgICAgICAtRiBkaXNhYmxlX2NvbnRlbnRfdHlwZV9kZXRlY3Rpb249dHJ1ZSBcCiAgICAgICAgICAgIC0tZm9ybS1zdHJpbmcgY2FwdGlvbj0iJGNhcHRpb24iIFwKICAgICAgICAgICAgIiR7dGh1bWJfYXJnc1tAXX0iIFwKICAgICAgICAgICAgLS1mb3JtLXN0cmluZyBkb2N1bWVudD0iZmlsZTovLy9kbC8kTkFNRSIgJgogICAgICAgICAgcGlkPSQhCiAgICAgICAgICB3aGlsZSBraWxsIC0wICRwaWQgMj4vZGV2L251bGw7IGRvCiAgICAgICAgICAgIHNsZWVwIDUKICAgICAgICAgICAga2lsbCAtMCAkcGlkIDI+L2Rldi9udWxsIHx8IGJyZWFrCiAgICAgICAgICAgIGVsPSQocHl0aG9uMyAtYyAiaW1wb3J0IHRpbWU7cHJpbnQodGltZS50aW1lKCktJHN0YXJ0KSIpCiAgICAgICAgICAgIHB5dGhvbjMgIiRSVU5ORVJfVEVNUC9wcm9ncmVzcy5weSIgdXAgIiRTSVpFIiAiJGVsIiAiJGRzcGVlZCIgIiROQU1FIiB8fCB0cnVlCiAgICAgICAgICBkb25lCiAgICAgICAgICB3YWl0ICRwaWQgfHwgdHJ1ZQogICAgICAgICAgdXNlYz0kKHB5dGhvbjMgLWMgImltcG9ydCB0aW1lO3ByaW50KHRpbWUudGltZSgpLSRzdGFydCkiKQogICAgICAgICAgZ3JlcCAtcSAnIm9rIjp0cnVlJyAiJFJVTk5FUl9URU1QL3VwLmpzb24iIHx8IHsgaGVhZCAtYyAzMDAgIiRSVU5ORVJfVEVNUC91cC5qc29uIjsgZXhpdCAxOyB9CiAgICAgICAgICBweXRob24zICIkUlVOTkVSX1RFTVAvcHJvZ3Jlc3MucHkiIGRvbmUgIiRTSVpFIiAiJERTRUMiICIkdXNlYyIgIiROQU1FIiB8fCB0cnVlCgogICAgICAtIG5hbWU6IFRlbGwgdGhlIGFwcCBpdCBmYWlsZWQKICAgICAgICBpZjogZmFpbHVyZSgpCiAgICAgICAgZW52OgogICAgICAgICAgUkVBU09OOiAke3sgc3RlcHMuZGwub3V0cHV0cy5yZWFzb24gfX0KICAgICAgICBydW46IHwKICAgICAgICAgIHJlYXNvbj0iJFJFQVNPTiIKICAgICAgICAgIFsgLXogIiRyZWFzb24iIF0gJiYgcmVhc29uPSJzZWUgdGhlIHJ1biBsb2ciCiAgICAgICAgICBweXRob24zICIkUlVOTkVSX1RFTVAvcHJvZ3Jlc3MucHkiIGZhaWwgIiRyZWFzb24iIHx8IHRydWUKICAgICAgICAgIGN1cmwgLXMgImh0dHBzOi8vYXBpLnRlbGVncmFtLm9yZy9ib3QkQk9UX1RPS0VOL3NlbmRNZXNzYWdlIiBcCiAgICAgICAgICAgIC0tZGF0YS11cmxlbmNvZGUgY2hhdF9pZD0iJENIQVRfSUQiIFwKICAgICAgICAgICAgLS1kYXRhLXVybGVuY29kZSB0ZXh0PSIjZW50aW55X2ZhaWwgJFJFUVVFU1RfSUQKICAgICAgICAgICRyZWFzb24iID4gL2Rldi9udWxsIHx8IHRydWUKCiAgICAgIC0gbmFtZTogQ2xlYW4gdXAKICAgICAgICBpZjogYWx3YXlzKCkKICAgICAgICBydW46IHwKICAgICAgICAgIGRvY2tlciBybSAtZiBib3RhcGkgPiAvZGV2L251bGwgMj4mMSB8fCB0cnVlCiAgICAgICAgICBybSAtcmYgIiRSVU5ORVJfVEVNUC9kbCIKICAgICAgICAgIGlmIFsgIiRUSFVNQiIgPSAiMSIgXTsgdGhlbgogICAgICAgICAgICBzaGE9JChjdXJsIC1zIC1IICJBdXRob3JpemF0aW9uOiBCZWFyZXIgJEdIX1RPS0VOIiAiaHR0cHM6Ly9hcGkuZ2l0aHViLmNvbS9yZXBvcy8kUkVQTy9jb250ZW50cy90aHVtYnMvJFJFUVVFU1RfSUQuanBnIiB8IHB5dGhvbjMgLWMgJ2ltcG9ydCBqc29uLHN5cztwcmludChqc29uLmxvYWQoc3lzLnN0ZGluKS5nZXQoInNoYSIsIiIpKScgMj4vZGV2L251bGwgfHwgdHJ1ZSkKICAgICAgICAgICAgaWYgWyAtbiAiJHNoYSIgXTsgdGhlbgogICAgICAgICAgICAgIGN1cmwgLXMgLVggREVMRVRFIC1IICJBdXRob3JpemF0aW9uOiBCZWFyZXIgJEdIX1RPS0VOIiAiaHR0cHM6Ly9hcGkuZ2l0aHViLmNvbS9yZXBvcy8kUkVQTy9jb250ZW50cy90aHVtYnMvJFJFUVVFU1RfSUQuanBnIiBcCiAgICAgICAgICAgICAgICAtZCAie1wibWVzc2FnZVwiOlwicmVtb3ZlIGljb25cIixcInNoYVwiOlwiJHNoYVwifSIgPiAvZGV2L251bGwgfHwgdHJ1ZQogICAgICAgICAgICBmaQogICAgICAgICAgZmkK"
    private const val KEY_ALIAS = "inu_uploader"

    private val prefs by lazy { InuPrefs.of("inugram_uploader") }

    class Request(
        val id: String, val url: String, val target: Long, val targetTitle: String, var status: String,
        val time: Long, var runUrl: String? = null, var reason: String? = null, var fileName: String? = null,
    ) {
        fun json(): JSONObject = JSONObject().put("id", id).put("url", url).put("target", target).put("targetTitle", targetTitle)
            .put("status", status).put("time", time).put("run", runUrl).put("reason", reason).put("name", fileName)

        companion object {
            fun from(o: JSONObject) = Request(
                o.optString("id"), o.optString("url"), o.optLong("target"), o.optString("targetTitle"), o.optString("status"),
                o.optLong("time"), o.optString("run").takeIf { it.isNotEmpty() && it != "null" }, o.optString("reason").takeIf { it.isNotEmpty() && it != "null" },
                o.optString("name").takeIf { it.isNotEmpty() && it != "null" },
            )
        }
    }

    var login: String?
        get() = prefs.getString("login", null)
        set(v) = prefs.edit().putString("login", v).apply()
    var branch: String
        get() = prefs.getString("branch", "main") ?: "main"
        set(v) = prefs.edit().putString("branch", v).apply()
    var repoReady: Boolean
        get() = prefs.getBoolean("repo_ready", false)
        set(v) = prefs.edit().putBoolean("repo_ready", v).apply()
    var secretsReady: Boolean
        get() = prefs.getBoolean("secrets_ready", false)
        set(v) = prefs.edit().putBoolean("secrets_ready", v).apply()
    var botUsername: String?
        get() = prefs.getString("bot_username", null)
        set(v) = prefs.edit().putString("bot_username", v).apply()
    var workflowHash: Int
        get() = prefs.getInt("workflow_hash", 0)
        set(v) = prefs.edit().putInt("workflow_hash", v).apply()
    var tested: Boolean
        get() = prefs.getBoolean("tested", false)
        set(v) = prefs.edit().putBoolean("tested", v).apply()

    fun botId(): Long = botToken()?.substringBefore(':')?.toLongOrNull() ?: 0L

    fun ready(): Boolean = token() != null && repoReady && secretsReady && botToken() != null

    fun token(): String? = open("gh")
    fun setToken(v: String?) = seal("gh", v)
    fun botToken(): String? = open("bot")
    fun setBotToken(v: String?) = seal("bot", v)

    fun reset() {
        prefs.edit().clear().apply()
    }

    // ---- requests

    fun requests(): MutableList<Request> = try {
        val arr = JSONArray(prefs.getString("requests", "[]"))
        MutableList(arr.length()) { Request.from(arr.getJSONObject(it)) }
    } catch (_: Throwable) {
        ArrayList()
    }

    fun save(list: List<Request>) {
        val arr = JSONArray()
        list.sortedByDescending { it.time }.take(50).forEach { arr.put(it.json()) }
        prefs.edit().putString("requests", arr.toString()).apply()
    }

    fun update(id: String, block: (Request) -> Unit): Request? {
        val list = requests()
        val r = list.firstOrNull { it.id == id } ?: return null
        block(r)
        save(list)
        return r
    }

    // ---- keystore

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return gen.generateKey()
    }

    private fun seal(name: String, value: String?) {
        if (value == null) {
            prefs.edit().remove(name).apply()
            return
        }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val data = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            prefs.edit().putString(name, Base64.encodeToString(data, Base64.NO_WRAP)).apply()
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    private fun open(name: String): String? {
        val stored = prefs.getString(name, null) ?: return null
        return try {
            val data = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
            String(cipher.doFinal(data, 12, data.size - 12), Charsets.UTF_8)
        } catch (e: Throwable) {
            FileLog.e(e)
            null
        }
    }
}
