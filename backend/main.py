import os
import time
import json
import re
from pathlib import Path

from dotenv import load_dotenv
from fastapi import FastAPI, File, Form, UploadFile, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from google import genai
from google.genai import types


# ==================================================
# CONFIGURATION
# ==================================================

BASE_DIR = Path(__file__).resolve().parent

load_dotenv(BASE_DIR / ".env")

API_KEY = os.getenv("GEMINI_API_KEY")

MODEL_NAME = os.getenv(
    "GEMINI_MODEL",
    "gemini-3.8-flash"
)

FALLBACK_MODEL = os.getenv(
    "GEMINI_FALLBACK_MODEL",
    "gemini-3.5-flash-lite"
)


# ==================================================
# FASTAPI APP
# ==================================================

app = FastAPI(
    title="VoiceSahay AI",
    description="AI-powered multilingual physical form assistant",
    version="1.0.0"
)


# ==================================================
# CORS
# ==================================================

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=False,
    allow_methods=["*"],
    allow_headers=["*"],
)


# ==================================================
# HOME
# ==================================================

@app.get("/")
def home():

    return {
        "status": "running",
        "app": "VoiceSahay AI",
        "message": "AI backend is ready"
    }


# ==================================================
# HEALTH CHECK
# ==================================================

@app.get("/health")
def health():

    return {
        "status": "healthy",
        "gemini_configured": bool(API_KEY),
        "primary_model": MODEL_NAME,
        "fallback_model": FALLBACK_MODEL
    }


# ==================================================
# JSON HELPER
# ==================================================

def extract_json(text: str):

    text = text.strip()

    # Remove Markdown JSON fences if present
    text = re.sub(
        r"^```(?:json)?\s*",
        "",
        text
    )

    text = re.sub(
        r"\s*```$",
        "",
        text
    )

    return json.loads(text)


# ==================================================
# COORDINATE VALIDATION
# ==================================================

def validate_coordinates(field):

    coordinate_keys = [
        "x",
        "y",
        "width",
        "height"
    ]

    for key in coordinate_keys:

        value = field.get(key, 0)

        try:
            value = int(float(value))

        except (ValueError, TypeError):
            value = 0

        field[key] = max(
            0,
            min(1000, value)
        )

    # Ensure valid dimensions

    field["width"] = max(
        1,
        field["width"]
    )

    field["height"] = max(
        1,
        field["height"]
    )

    # Prevent boxes from exceeding page bounds

    field["width"] = min(
        field["width"],
        1000 - field["x"]
    )

    field["height"] = min(
        field["height"],
        1000 - field["y"]
    )

    return field


# ==================================================
# GEMINI RETRY + FALLBACK
# ==================================================

def generate_with_fallback(
    client,
    prompt,
    uploaded_part
):

    models_to_try = [
        MODEL_NAME,
        FALLBACK_MODEL
    ]

    # Remove duplicate model names

    models_to_try = list(
        dict.fromkeys(models_to_try)
    )

    last_error = None

    for model in models_to_try:

        # Two attempts per model

        for attempt in range(2):

            try:

                print(
                    f"\nTrying model: {model}"
                )

                print(
                    f"Attempt: {attempt + 1}"
                )

                response = client.models.generate_content(
                    model=model,
                    contents=[
                        prompt,
                        uploaded_part
                    ],
                    config=types.GenerateContentConfig(
                        temperature=0.1,
                        response_mime_type="application/json"
                    )
                )

                response_text = response.text

                if not response_text:

                    raise ValueError(
                        "Gemini returned an empty response."
                    )

                print(
                    f"\nSUCCESS! Model used: {model}"
                )

                return response_text, model

            except Exception as error:

                last_error = error

                error_text = str(error)

                print(
                    f"\nModel error: {error_text}"
                )

                # Identify temporary or model availability errors

                retryable = (
                    "503" in error_text
                    or "429" in error_text
                    or "UNAVAILABLE" in error_text
                    or "RESOURCE_EXHAUSTED" in error_text
                    or "timeout" in error_text.lower()
                    or "404" in error_text
                    or "NOT_FOUND" in error_text
                )

                # Retry temporary errors once

                if retryable and attempt == 0:

                    print(
                        "Retrying in 2 seconds..."
                    )

                    time.sleep(2)

                    continue

                # Move to next model

                print(
                    f"Switching from {model}"
                )

                break

    raise RuntimeError(
        "All configured Gemini models failed. "
        f"Last error: {last_error}"
    )


# ==================================================
# ANALYZE FORM API
# ==================================================

@app.post("/api/analyze-form")
async def analyze_form(
    file: UploadFile = File(...),
    language: str = Form("English")
):

    # --------------------------------------------------
    # API KEY CHECK
    # --------------------------------------------------

    if not API_KEY:

        raise HTTPException(
            status_code=500,
            detail=(
                "Gemini API key is missing. "
                "Configure backend/.env"
            )
        )

    # --------------------------------------------------
    # FILE VALIDATION
    # --------------------------------------------------

    supported_types = {
        "image/jpeg",
        "image/png",
        "image/webp",
        "application/pdf"
    }

    if file.content_type not in supported_types:

        raise HTTPException(
            status_code=400,
            detail=(
                "Unsupported file. "
                "Upload JPG, PNG, WEBP, or PDF."
            )
        )

    file_bytes = await file.read()

    max_size = 10 * 1024 * 1024

    if len(file_bytes) > max_size:

        raise HTTPException(
            status_code=413,
            detail="Maximum file size is 10 MB."
        )

    if not file_bytes:

        raise HTTPException(
            status_code=400,
            detail="Uploaded file is empty."
        )

    # --------------------------------------------------
    # DYNAMIC AI PROMPT
    # --------------------------------------------------

    prompt = f"""
You are VoiceSahay, an intelligent multilingual
physical form-filling assistant.

Analyze the ACTUAL uploaded document.

The document could be a government form, bank form,
application, registration form, medical form,
or any other physical form.

Selected user language: {language}

RULES:

1. Do not assume a fixed form structure.

2. Detect actual labels and fields visible in the document.

3. Identify answer areas, checkboxes, tables,
   blank spaces, and signature areas.

4. Generate simple conversational questions for
   information the user must provide.

5. Questions must be in {language}.

6. Do not invent fields or labels.

7. Do not ask for information already printed
   or pre-filled on the document.

8. Do not invent answers.

9. Ask only useful questions.

10. Detect the approximate location of each answer area.

11. Coordinates must be normalized from 0 to 1000.

12. x = left position
    y = top position
    width = answer area width
    height = answer area height

13. Coordinates must correspond to the original page.

14. Keep fields in top-to-bottom reading order.

15. If the location is uncertain, lower confidence
    and explain in notes.

16. Do not answer the questions yourself.

17. For checkbox fields, identify available options.

18. If multiple pages exist, identify page number.

19. Return only valid JSON.

Use this structure:

{{
  "document_title": "Detected title",
  "document_language": "Document language",
  "form_description": "Short description",
  "page_count": 1,
  "fields": [
    {{
      "id": "field_1",
      "label": "Printed label",
      "question": "Question in {language}",
      "field_type": "text",
      "required": false,
      "options": [],
      "page_number": 1,
      "answer_area": {{
        "x": 100,
        "y": 200,
        "width": 300,
        "height": 50
      }},
      "confidence": 0.95,
      "notes": ""
    }}
  ]
}}

Allowed field types:

text
number
date
checkbox
radio
dropdown
signature
address
phone
email
other

If no fillable fields are detected,
return an empty fields array.

Do not add Markdown fences.
Return JSON only.
"""

    # --------------------------------------------------
    # AI ANALYSIS
    # --------------------------------------------------

    try:

        client = genai.Client(
            api_key=API_KEY
        )

        uploaded_part = types.Part.from_bytes(
            data=file_bytes,
            mime_type=file.content_type
        )

        # Call primary model and backup automatically

        response_text, used_model = generate_with_fallback(
            client=client,
            prompt=prompt,
            uploaded_part=uploaded_part
        )

        result = extract_json(response_text)

        # --------------------------------------------------
        # VALIDATE FIELDS
        # --------------------------------------------------

        if "fields" not in result:

            result["fields"] = []

        if not isinstance(
            result["fields"],
            list
        ):

            raise ValueError(
                "Invalid fields returned by Gemini."
            )

        processed_fields = []

        for index, field in enumerate(
            result["fields"]
        ):

            if not isinstance(
                field,
                dict
            ):
                continue

            field.setdefault(
                "id",
                f"field_{index + 1}"
            )

            field.setdefault(
                "label",
                f"Field {index + 1}"
            )

            field.setdefault(
                "question",
                f"Please provide {field['label']}."
            )

            field.setdefault(
                "field_type",
                "text"
            )

            field.setdefault(
                "required",
                False
            )

            field.setdefault(
                "options",
                []
            )

            field.setdefault(
                "confidence",
                0.5
            )

            field.setdefault(
                "notes",
                ""
            )

            field.setdefault(
                "page_number",
                1
            )

            # Validate answer-area coordinates

            area = field.get(
                "answer_area",
                {}
            )

            if not isinstance(
                area,
                dict
            ):

                area = {}

            area.setdefault(
                "x",
                0
            )

            area.setdefault(
                "y",
                0
            )

            area.setdefault(
                "width",
                100
            )

            area.setdefault(
                "height",
                50
            )

            field["answer_area"] = validate_coordinates(
                area
            )

            processed_fields.append(
                field
            )

        result["fields"] = processed_fields

        # --------------------------------------------------
        # DEFAULT DOCUMENT INFORMATION
        # --------------------------------------------------

        result.setdefault(
            "document_title",
            "Uploaded Form"
        )

        result.setdefault(
            "document_language",
            "Unknown"
        )

        result.setdefault(
            "form_description",
            "Document analyzed by VoiceSahay AI."
        )

        result.setdefault(
            "page_count",
            1
        )

        # --------------------------------------------------
        # SUCCESS RESPONSE
        # --------------------------------------------------

        return {
            "success": True,
            "message": "Form analyzed successfully.",
            "selected_language": language,
            "model": used_model,
            "analysis": result
        }

    # --------------------------------------------------
    # ERROR HANDLING
    # --------------------------------------------------

    except json.JSONDecodeError:

        raise HTTPException(
            status_code=500,
            detail=(
                "AI returned invalid JSON. "
                "Try uploading a clearer document."
            )
        )

    except Exception as error:

        print(
            "\nVOICE SAHAY ERROR:",
            str(error)
        )

        raise HTTPException(
            status_code=500,
            detail=str(error)
        )


# ==================================================
# SERVER
# ==================================================

if __name__ == "__main__":

    import uvicorn

    uvicorn.run(
        "backend.main:app",
        host="0.0.0.0",
        port=8000,
        reload=True
    )