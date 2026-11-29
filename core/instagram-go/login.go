package main

import (
	"context"
	"errors"
	"time"

	"maunium.net/go/mautrix/bridgev2"

	"go.mau.fi/mautrix-meta/pkg/messagix/cookies"
	"go.mau.fi/mautrix-meta/pkg/messagix/types"
)

// loginStep is what the apps render: a list of fields to fill, or something to wait for
// (an approval on another device), with Instagram's own instructions.
type loginStep struct {
	Type         string        `json:"type"`
	ID           string        `json:"id"`
	Instructions string        `json:"instructions"`
	Fields       []loginField  `json:"fields,omitempty"`
	Display      *loginDisplay `json:"display,omitempty"`
	CanCancel    bool          `json:"can_cancel,omitempty"`
}

type loginField struct {
	ID             string        `json:"id"`
	Type           string        `json:"type"`
	Name           string        `json:"name"`
	Description    string        `json:"description,omitempty"`
	DefaultValue   string        `json:"default_value,omitempty"`
	AutofillDomain string        `json:"autofill_domain,omitempty"`
	Options        []loginOption `json:"options,omitempty"`
	Optional       bool          `json:"optional,omitempty"`
}

type loginOption struct {
	Value string `json:"value"`
	Label string `json:"label"`
}

type loginDisplay struct {
	Type     string `json:"type"`
	Data     string `json:"data,omitempty"`
	ImageURL string `json:"image_url,omitempty"`
}

type loginState struct{}

// The first step: the account and its password, as Instagram's app asks for them.
func credentialsStep() loginStep {
	return loginStep{
		Type: "user_input",
		ID:   "credentials",
		Fields: []loginField{
			{ID: "username", Type: "username", Name: "Username, email or phone number", AutofillDomain: "instagram.com"},
			{ID: "password", Type: "password", Name: "Password", AutofillDomain: "instagram.com"},
		},
	}
}

func normalizeStep(step *bridgev2.LoginStep) loginStep {
	result := loginStep{Type: string(step.Type), ID: step.StepID, Instructions: step.Instructions.Text}
	if params := step.UserInputParams; params != nil {
		result.CanCancel = params.CanCancel
		for _, field := range params.Fields {
			normalized := loginField{
				ID:             field.ID,
				Type:           string(field.Type),
				Name:           field.Name.Text,
				Description:    field.Description.Text,
				DefaultValue:   field.DefaultValue,
				AutofillDomain: field.AutofillDomain,
				Optional:       field.Optional,
			}
			for _, option := range field.Options {
				label := option.Label.Text
				if label == "" {
					label = option.Value
				}
				normalized.Options = append(normalized.Options, loginOption{Value: option.Value, Label: label})
			}
			result.Fields = append(result.Fields, normalized)
		}
	}
	if params := step.DisplayAndWaitParams; params != nil {
		result.Display = &loginDisplay{Type: string(params.Type), Data: params.Data, ImageURL: params.ImageURL}
		result.CanCancel = params.CanCancel
	}
	return result
}

// loginSubmit advances the sign-in. With no login in progress, input must hold "username"
// and "password"; afterwards it holds the fields of the previous step (empty to wait on a
// display step, which returns once the service moved on). Returns {"step": …} or
// {"complete": account}.
func (c *client) loginSubmit(_ context.Context, input map[string]string) (any, error) {
	c.loginMu.Lock()
	defer c.loginMu.Unlock()

	c.lock.Lock()
	if c.login == nil {
		if input["username"] == "" || input["password"] == "" {
			c.lock.Unlock()
			return map[string]any{"step": credentialsStep()}, nil
		}
		jar := &cookies.Cookies{Platform: types.Instagram}
		jar.UpdateValues(nil)
		c.login = c.newInstameow(jar)
		c.loginState = &loginState{}
		c.loginCtx, c.loginStop = context.WithCancelCause(context.Background())
	}
	login, loginCtx := c.login, c.loginCtx
	c.lock.Unlock()

	if input == nil {
		input = map[string]string{}
	}
	step, err := login.DoInstagramCAALoginSteps(loginCtx, input)

	c.lock.Lock()
	defer c.lock.Unlock()
	if err != nil {
		if !errors.Is(err, bridgev2.ErrLoginStepCancelled) {
			c.endLoginLocked()
		}
		return nil, loginError(err)
	}
	if step != nil {
		return map[string]any{"step": normalizeStep(step)}, nil
	}
	native := login.GetInstagramNativeSession()
	jar := login.GetCookies()
	c.endLoginLocked()
	if native == nil || native.Authorization == "" || native.UserID == "" {
		return nil, withKind(errorInternal, errors.New("Instagram did not return a session"))
	}
	c.sessionMu.Lock()
	c.session = &session{Cookies: jar, Native: native, Device: c.device}
	c.sessionMu.Unlock()
	// A new session starts without the pause an ended one may have left.
	c.limiter.clear()
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
	defer cancel()
	account, err := c.connectLocked(ctx)
	if err != nil {
		return nil, err
	}
	return map[string]any{"complete": account}, nil
}

func (c *client) endLoginLocked() {
	if c.loginStop != nil {
		c.loginStop(bridgev2.ErrLoginStepCancelled)
	}
	if c.login != nil {
		c.login.ClearInstagramCAALoginState()
	}
	c.login, c.loginState, c.loginCtx, c.loginStop = nil, nil, nil, nil
}

// loginCancel abandons the sign-in, including a wait for an approval in progress.
func (c *client) loginCancel(_ context.Context) (any, error) {
	c.lock.Lock()
	stop := c.loginStop
	c.lock.Unlock()
	if stop != nil {
		stop(bridgev2.ErrLoginStepCancelled)
	}
	c.loginMu.Lock()
	defer c.loginMu.Unlock()
	c.lock.Lock()
	defer c.lock.Unlock()
	c.endLoginLocked()
	return true, nil
}

func loginError(err error) error {
	var response bridgev2.RespError
	if errors.As(err, &response) {
		return withKind("login", errors.New(response.Err))
	}
	return err
}
